package app.http;

import app.service.GeminiClient;
import app.util.ImageCompressor;
import app.util.JsonHelper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * 處理 POST /food/recognize 請求，負責表單驗證、圖片壓縮、呼叫辨識服務與記錄伺服器 Log。
 */
public final class FoodHandler implements HttpHandler {

    // 限制單次圖片上傳上限為 15 MB，避免大型請求一次性讀入記憶體造成 OOM
    private static final int MAX_UPLOAD_BYTES = 15 * 1024 * 1024;
    private static final String IMAGE_FIELD_NAME = "image";
    private static final String NOTE_FIELD_NAME = "note";
    private static final String MODE_FIELD_NAME = "mode";
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final GeminiClient geminiClient;

    public FoodHandler(GeminiClient geminiClient) {
        this.geminiClient = geminiClient;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        long startNanos = System.nanoTime();
        try {
            if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
                sendJson(exchange, 405, "{\"detail\": \"僅支援 POST 方法\"}");
                return;
            }
            processRecognizeRequest(exchange, startNanos);
        } catch (IllegalArgumentException e) {
            logFailure(startNanos, 400, e.getMessage());
            sendJson(exchange, 400, "{\"detail\": " + JsonHelper.quote(e.getMessage()) + "}");
        } catch (Exception e) {
            logFailure(startNanos, 500, e.getMessage());
            sendJson(exchange, 500, "{\"detail\": " + JsonHelper.quote(e.getMessage()) + "}");
        } finally {
            exchange.close();
        }
    }

    private void processRecognizeRequest(HttpExchange exchange, long startNanos) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        byte[] rawBody = readRequestBodyWithLimit(exchange.getRequestBody());

        if (contentType != null && contentType.toLowerCase().contains("application/json")) {
            processTextOnlyJson(exchange, startNanos, rawBody);
            return;
        }

        Map<String, MultipartParser.MultipartFile> parts = MultipartParser.parseAll(rawBody, contentType);
        MultipartParser.MultipartFile imageFile = parts.get(IMAGE_FIELD_NAME);
        String note = extractOptionalText(parts.get(NOTE_FIELD_NAME));
        String mode = normalizeMode(extractOptionalText(parts.get(MODE_FIELD_NAME)));

        boolean hasImagePart = imageFile != null
                && ((imageFile.fileName() != null && !imageFile.fileName().isBlank()) || imageFile.bytes().length > 0);
        if (!hasImagePart) {
            if (note == null) {
                throw new IllegalArgumentException("請上傳食物圖片或輸入文字描述");
            }
            String resultJson = geminiClient.analyzeText(note, mode);
            logTextSuccess(startNanos, mode, note, resultJson);
            sendJson(exchange, 200, "{\"result\": " + resultJson + "}");
            return;
        }

        validateImageFile(imageFile);
        ImageCompressor.CompressedImage prepared =
                ImageCompressor.compressIfNeeded(imageFile.bytes(), imageFile.contentType());
        String resultJson = geminiClient.analyzeImage(prepared.bytes(), prepared.mimeType(), note, mode);
        logSuccess(startNanos, mode, imageFile, prepared, note, resultJson);
        sendJson(exchange, 200, "{\"result\": " + resultJson + "}");
    }

    private void processTextOnlyJson(HttpExchange exchange, long startNanos, byte[] rawBody) throws IOException {
        Map<String, Object> body = JsonHelper.asMap(JsonHelper.parse(new String(rawBody, StandardCharsets.UTF_8)));
        String note = body != null ? JsonHelper.asString(body.get(NOTE_FIELD_NAME), "").trim() : "";
        if (note.isEmpty()) {
            throw new IllegalArgumentException("JSON 請求必須包含非空的 note 描述欄位");
        }
        String mode = normalizeMode(body != null ? JsonHelper.asString(body.get(MODE_FIELD_NAME), "meal") : "meal");
        String resultJson = geminiClient.analyzeText(note, mode);
        logTextSuccess(startNanos, mode, note, resultJson);
        sendJson(exchange, 200, "{\"result\": " + resultJson + "}");
    }

    private String normalizeMode(String rawMode) {
        return "nutrition_label".equalsIgnoreCase(rawMode) ? "nutrition_label" : "meal";
    }

    private void validateImageFile(MultipartParser.MultipartFile imageFile) {
        if (!imageFile.contentType().toLowerCase().startsWith("image/")) {
            throw new IllegalArgumentException("請上傳圖片檔案");
        }
        if (imageFile.bytes().length == 0) {
            throw new IllegalArgumentException("上傳的圖片檔案不可為空");
        }
    }

    private String extractOptionalText(MultipartParser.MultipartFile textPart) {
        if (textPart == null || textPart.bytes().length == 0) {
            return null;
        }
        String text = new String(textPart.bytes(), StandardCharsets.UTF_8).trim();
        return text.isEmpty() ? null : text;
    }

    private byte[] readRequestBodyWithLimit(InputStream input) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int total = 0;
        int read;
        while ((read = input.read(chunk)) != -1) {
            total += read;
            if (total > MAX_UPLOAD_BYTES) {
                throw new IllegalArgumentException("上傳檔案超過 15 MB 上限");
            }
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }

    private void logSuccess(
            long startNanos,
            String mode,
            MultipartParser.MultipartFile original,
            ImageCompressor.CompressedImage prepared,
            String note,
            String resultJson) {
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        String fileName = original.fileName() != null ? original.fileName() : "unknown";
        String sizeInfo = prepared.compressed()
                ? String.format("%.1fKB -> %.1fKB(壓縮)", original.bytes().length / 1024.0, prepared.bytes().length / 1024.0)
                : String.format("%.1fKB(原圖)", original.bytes().length / 1024.0);
        String modeTag = "nutrition_label".equals(mode) ? " [OCR標示]" : "";
        String noteInfo = note != null ? " | note=\"" + note + "\"" : "";
        String digest = extractLogDigest(resultJson);
        System.out.printf("[%s] POST /food/recognize 200%s | %dms | %s (%s)%s | %s%n",
                LocalTime.now().format(TIME_FMT), modeTag, elapsedMs, fileName, sizeInfo, noteInfo, digest);
    }

    private void logTextSuccess(long startNanos, String mode, String note, String resultJson) {
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        String modeTag = "nutrition_label".equals(mode) ? " [OCR標示]" : "";
        System.out.printf("[%s] POST /food/recognize 200%s | %dms | (純文字描述) | note=\"%s\" | %s%n",
                LocalTime.now().format(TIME_FMT), modeTag, elapsedMs, note, extractLogDigest(resultJson));
    }

    private void logFailure(long startNanos, int statusCode, String message) {
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        System.err.printf("[%s] POST /food/recognize %d | %dms | 錯誤: %s%n",
                LocalTime.now().format(TIME_FMT), statusCode, elapsedMs, message);
    }

    // 擷取關鍵摘要（餐點名稱、熱量或 summary）供伺服器終端機快速檢視，避免整段 JSON 洗版
    private String extractLogDigest(String resultJson) {
        try {
            Map<String, Object> map = JsonHelper.asMap(JsonHelper.parse(resultJson));
            if (map == null) {
                return "完成";
            }
            Object foodName = map.get("food_name");
            Object calories = map.get("calories_kcal");
            Object summary = map.get("summary");
            if (foodName != null || calories != null) {
                return "餐點=" + foodName + ", 熱量=" + calories + "kcal";
            }
            if (summary instanceof String text) {
                return text.length() > 40 ? text.substring(0, 40) + "..." : text;
            }
            return "完成";
        } catch (Exception ignored) {
            return "完成";
        }
    }

    public static void sendJson(HttpExchange exchange, int statusCode, String jsonBody) throws IOException {
        byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(statusCode, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
