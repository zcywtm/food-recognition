package app;

import app.config.EnvConfig;
import app.http.MultipartParser;
import app.model.NutritionModels.UserProfile;
import app.repository.NutritionStorage;
import app.service.GeminiClient;
import app.service.NutritionService;
import app.util.ImageCompressor;
import app.util.JsonHelper;
import com.sun.net.httpserver.HttpServer;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

/**
 * 純標準庫整合與單元測試（不需外部測試框架或真實 API 金鑰）。
 */
public final class SmokeTest {

    public static void main(String[] args) throws Exception {
        testJsonHelper();
        testMultipartBinaryPreservation();
        testImageCompressor();
        testGeminiResponseExtraction();
        testNutritionServiceAndStorage();
        testHttpEndpoints();
        System.out.println("ALL SMOKE TESTS PASSED");
    }

    private static void testNutritionServiceAndStorage() throws Exception {
        Path tempDir = Files.createTempDirectory("fitness-test-");
        NutritionService service = new NutritionService(new NutritionStorage(tempDir));
        service.saveProfile(new UserProfile("male", 25, 172, 68, 1.55, "cut"));
        var dash1 = service.addMeal("雞胸肉便當", 1.0, 580, 42, 60, 14, 6);
        if (dash1.targets().tdee() <= 0 || dash1.intake().calories() != 580 || dash1.advice().isEmpty()) {
            throw new AssertionError("NutritionService 計算或建議結果異常");
        }
        String mealId = dash1.meals().get(0).id();
        var dashEdited = service.updateMeal(mealId, "舒肥雞胸便當", 1.0, 520, 45, 50, 12, 6);
        assertEqual(520, dashEdited.intake().calories(), "NutritionService 修改餐點熱量失敗");
        assertEqual("舒肥雞胸便當", dashEdited.meals().get(0).foodName(), "NutritionService 修改餐點名稱失敗");

        var dash2 = service.deleteMeal(mealId);
        if (!dash2.meals().isEmpty() || dash2.intake().calories() != 0) {
            throw new AssertionError("NutritionService 刪除餐點紀錄失敗");
        }

        int seeded = service.seedDemoData();
        var weekly = service.getWeeklyAnalysis(java.time.LocalDate.now().minusWeeks(1));
        if (seeded < 10 || weekly.availableWeeks().size() < 3 || weekly.activeDays() == 0 || weekly.weeklyAdvice().isEmpty()) {
            throw new AssertionError("週分析或假資料產生結果異常: weeks=" + weekly.availableWeeks().size());
        }

        // 驗證週平均以實際有紀錄天數(2天)計算，而非固定除以7天
        Path partialDir = Files.createTempDirectory("fitness-partial-week-");
        NutritionStorage partialStorage = new NutritionStorage(partialDir);
        java.time.LocalDate monday = java.time.LocalDate.of(2026, 11, 16);
        partialStorage.saveMeals(monday, java.util.List.of(
                new app.model.NutritionModels.MealLogEntry("1", "早午餐", 1.0, "10:00", 600, 30, 50, 20, 5)));
        partialStorage.saveMeals(monday.plusDays(2), java.util.List.of(
                new app.model.NutritionModels.MealLogEntry("2", "晚餐", 1.0, "19:00", 800, 40, 70, 30, 6)));
        var partialWeekly = new NutritionService(partialStorage).getWeeklyAnalysis(monday);
        assertEqual(2, partialWeekly.activeDays(), "實際有紀錄天數應為 2 天");
        assertEqual(700, partialWeekly.avgCalories(), "日均熱量應依 2 天計算為 700 kcal");

        String csv = new NutritionService(partialStorage).exportWeeklyCsv(monday);
        if (!csv.startsWith("\uFEFF日期,星期") || !csv.contains("週平均(依2天)")) {
            throw new AssertionError("CSV 匯出內容缺少 BOM 或週平均列: " + csv);
        }
    }

    private static void testImageCompressor() throws Exception {
        BufferedImage big = new BufferedImage(2000, 1500, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = big.createGraphics();
        g.setColor(Color.ORANGE);
        g.fillRect(0, 0, 2000, 1500);
        g.dispose();

        ByteArrayOutputStream pngOut = new ByteArrayOutputStream();
        ImageIO.write(big, "png", pngOut);
        var compressed = ImageCompressor.compressIfNeeded(pngOut.toByteArray(), "image/png");
        if (!compressed.compressed() || !"image/jpeg".equals(compressed.mimeType())) {
            throw new AssertionError("2000x1500 PNG 應觸發縮放並轉為 JPEG");
        }

        byte[] unsupported = new byte[]{1, 2, 3, 4};
        var fallback = ImageCompressor.compressIfNeeded(unsupported, "image/webp");
        if (fallback.compressed() || !Arrays.equals(unsupported, fallback.bytes())) {
            throw new AssertionError("不支援格式應安全退回原圖位元組");
        }
    }

    private static void testJsonHelper() {
        String quoted = JsonHelper.quote("line1\n\"ok\"");
        assertEqual("\"line1\\n\\\"ok\\\"\"", quoted, "JSON 跳脫失敗");

        @SuppressWarnings("unchecked")
        Map<String, Object> parsed = (Map<String, Object>) JsonHelper.parse("{\"a\": 1, \"b\": [true, \"hi\"]}");
        assertEqual(1L, parsed.get("a"), "JSON 整數解析失敗");
    }

    private static void testMultipartBinaryPreservation() {
        // 故意在圖片二進位資料中塞入 \r\n 與 0xFF 等非 UTF-8 位元組，驗證解析不會毀損資料
        byte[] binaryPayload = new byte[]{(byte) 0xFF, (byte) 0xD8, 0x0D, 0x0A, 0x00, 0x7F};
        String boundary = "TestBoundary123";
        byte[] body = buildMultipartBody(boundary, "image", "sample.jpg", "image/jpeg", binaryPayload);

        var file = MultipartParser.extractFile(body, "multipart/form-data; boundary=" + boundary, "image")
                .orElseThrow(() -> new AssertionError("未解析出 image 欄位"));

        assertEqual("image/jpeg", file.contentType(), "Content-Type 不符");
        if (!Arrays.equals(binaryPayload, file.bytes())) {
            throw new AssertionError("二進位圖片位元組在 Multipart 解析後遭到修改");
        }
    }

    private static void testGeminiResponseExtraction() throws Exception {
        // 測試帶 markdown code fence 的 Gemini 回應能否正確清理並驗證
        String fakeGeminiJson = """
                {
                  "candidates": [
                    {
                      "content": {
                        "parts": [
                          {
                            "text": "```json\\n{\\"labels\\":[{\\"name\\":\\"apple\\",\\"score\\":0.95}]}\\n```"
                          }
                        ]
                      }
                    }
                  ]
                }
                """;
        var method = GeminiClient.class.getDeclaredMethod("extractNormalizedResultJson", String.class);
        method.setAccessible(true);
        String extracted = (String) method.invoke(null, fakeGeminiJson);
        if (!extracted.contains("\"apple\"")) {
            throw new AssertionError("未能正確解析 Gemini candidate 文字: " + extracted);
        }
    }

    private static void testHttpEndpoints() throws Exception {
        byte[] expectedBytes = new byte[]{1, 2, 3, 4, 5};
        GeminiClient stubClient = new GeminiClient(EnvConfig.load()) {
            @Override
            public String analyzeImage(byte[] imageBytes, String mimeType, String note, String mode) {
                if (!Arrays.equals(expectedBytes, imageBytes)) {
                    throw new AssertionError("Handler 傳入的圖片位元組與上傳內容不一致");
                }
                if (!"飯只吃一半".equals(note)) {
                    throw new AssertionError("未收到預期的補充說明 note，實際值: " + note);
                }
                if ("nutrition_label".equals(mode)) {
                    return "{\"food_name\":\"營養標示OCR\",\"calories_kcal\":240,\"confidence\":\"high\",\"summary\":\"OCR模式\"}";
                }
                return "{\"food_name\":\"香蕉\",\"calories_kcal\":95,\"labels\":[{\"name\":\"banana\",\"score\":0.98}],\"summary\":\"一根香蕉\"}";
            }

            @Override
            public String analyzeText(String description, String mode) {
                return "{\"food_name\":\"滷肉飯套餐\",\"calories_kcal\":550,\"summary\":\"依文字估算(" + mode + ")：" + description + "\"}";
            }

            @Override
            public String analyzeWeeklyReview(String weeklyContextSummary) {
                if (!weeklyContextSummary.contains("每日餐點明細")) {
                    throw new AssertionError("AI 週報未帶入每日餐點明細");
                }
                return "{\"overall_score\":\"86 / 100\",\"highlights\":[\"蛋白質穩定\"],\"issues\":[\"炸物略多\"],\"meal_swaps\":[\"炸豬排換烤雞腿\"],\"next_week_plan\":\"維持熱量赤字\"}";
            }
        };

        Path apiTempDir = Files.createTempDirectory("fitness-api-test-");
        NutritionService testNutritionService = new NutritionService(new NutritionStorage(apiTempDir));
        HttpServer server = Main.startServer("127.0.0.1", 0, stubClient, testNutritionService);
        int port = server.getAddress().getPort();
        HttpClient client = HttpClient.newHttpClient();
        try {
            // 1. 驗證 GET /
            HttpResponse<String> rootResp = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEqual(200, rootResp.statusCode(), "GET / 應回傳 200");

            // 1b. 驗證 GET /ui 測試網頁
            HttpResponse<String> uiResp = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/ui")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEqual(200, uiResp.statusCode(), "GET /ui 應回傳 200");
            if (!uiResp.body().contains("食物熱量辨識測試台")) {
                throw new AssertionError("GET /ui 未回傳預期的測試網頁內容");
            }

            // 2. 驗證上傳非圖片檔案應回傳 400
            String b1 = "B1";
            byte[] badBody = buildMultipartBody(b1, "image", "note.txt", "text/plain", "hello".getBytes(StandardCharsets.UTF_8));
            HttpResponse<String> badResp = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/food/recognize"))
                            .header("Content-Type", "multipart/form-data; boundary=" + b1)
                            .POST(HttpRequest.BodyPublishers.ofByteArray(badBody))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEqual(400, badResp.statusCode(), "非圖片檔案應回傳 400");

            // 3. 驗證正常圖片＋補充說明 note 上傳應回傳 200 與預期 JSON
            String b2 = "B2";
            byte[] okBody = buildMultipartBodyWithNote(b2, "image", "banana.png", "image/png", expectedBytes, "飯只吃一半");
            HttpResponse<String> okResp = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/food/recognize"))
                            .header("Content-Type", "multipart/form-data; boundary=" + b2)
                            .POST(HttpRequest.BodyPublishers.ofByteArray(okBody))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEqual(200, okResp.statusCode(), "合法圖片上傳應回傳 200");
            if (!okResp.body().contains("\"banana\"")) {
                throw new AssertionError("回應缺少預期辨識結果: " + okResp.body());
            }

            // 3b. 驗證免附圖片、純文字描述 (multipart 與 JSON) 皆可分析
            String b3 = "B3";
            byte[] textOnlyBody = ("--" + b3 + "\r\nContent-Disposition: form-data; name=\"note\"\r\n\r\n一碗滷肉飯加滷蛋\r\n--" + b3 + "--\r\n")
                    .getBytes(StandardCharsets.UTF_8);
            HttpResponse<String> textResp = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/food/recognize"))
                            .header("Content-Type", "multipart/form-data; boundary=" + b3)
                            .POST(HttpRequest.BodyPublishers.ofByteArray(textOnlyBody))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEqual(200, textResp.statusCode(), "純文字描述應回傳 200");
            if (!textResp.body().contains("滷肉飯套餐")) {
                throw new AssertionError("純文字分析回應異常: " + textResp.body());
            }

            HttpResponse<String> jsonTextResp = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/food/recognize"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"note\":\"地瓜一顆\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEqual(200, jsonTextResp.statusCode(), "JSON 純文字描述應回傳 200");

            HttpResponse<String> emptyJsonResp = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/food/recognize"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString("{\"note\":\"\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEqual(400, emptyJsonResp.statusCode(), "無圖片且無文字應回傳 400");

            // 4. 驗證 Java 後端營養 API (/api/profile, /api/meals, /api/dashboard)
            HttpResponse<String> profResp = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/profile"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(
                                    "{\"gender\":\"female\",\"age\":24,\"heightCm\":162,\"weightKg\":54,\"activityFactor\":1.375,\"goal\":\"cut\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEqual(200, profResp.statusCode(), "POST /api/profile 應回傳 200");
            if (!profResp.body().contains("\"tdee\"")) {
                throw new AssertionError("POST /api/profile 缺少 TDEE 計算結果: " + profResp.body());
            }

            HttpResponse<String> mealResp = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/meals"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(
                                    "{\"foodName\":\"鮭魚沙拉\",\"multiplier\":1,\"calories\":420,\"proteinG\":32,\"carbsG\":18,\"fatG\":22,\"fiberG\":6}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEqual(200, mealResp.statusCode(), "POST /api/meals 應回傳 200");
            if (!mealResp.body().contains("鮭魚沙拉") || !mealResp.body().contains("420")) {
                throw new AssertionError("POST /api/meals 未回傳預期紀錄: " + mealResp.body());
            }

            // 4b. 驗證 PUT /api/meals 修改餐點
            @SuppressWarnings("unchecked")
            var mealJson = (Map<String, Object>) JsonHelper.parse(mealResp.body());
            @SuppressWarnings("unchecked")
            var mealsList = (java.util.List<Object>) mealJson.get("meals");
            @SuppressWarnings("unchecked")
            String createdId = String.valueOf(((Map<String, Object>) mealsList.get(0)).get("id"));
            HttpResponse<String> putResp = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/meals"))
                            .header("Content-Type", "application/json")
                            .PUT(HttpRequest.BodyPublishers.ofString(
                                    "{\"id\":\"" + createdId + "\",\"foodName\":\"減醬鮭魚沙拉\",\"multiplier\":1,\"calories\":360,\"proteinG\":32,\"carbsG\":15,\"fatG\":18,\"fiberG\":6}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEqual(200, putResp.statusCode(), "PUT /api/meals 應回傳 200");
            if (!putResp.body().contains("減醬鮭魚沙拉") || !putResp.body().contains("360")) {
                throw new AssertionError("PUT /api/meals 未回傳修改後內容: " + putResp.body());
            }

            // 5. 驗證週分析與範例假資料 API (/api/demo-data, /api/weekly)
            HttpResponse<String> demoResp = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/demo-data"))
                            .POST(HttpRequest.BodyPublishers.noBody())
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEqual(200, demoResp.statusCode(), "POST /api/demo-data 應回傳 200");
            if (!demoResp.body().contains("\"availableWeeks\"")) {
                throw new AssertionError("POST /api/demo-data 缺少週分析資料: " + demoResp.body());
            }

            String lastWeek = java.time.LocalDate.now().minusWeeks(1).toString();
            HttpResponse<String> weeklyResp = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/weekly?weekStart=" + lastWeek))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEqual(200, weeklyResp.statusCode(), "GET /api/weekly 應回傳 200");
            if (!weeklyResp.body().contains("\"avgCalories\"") || !weeklyResp.body().contains("\"weeklyAdvice\"")) {
                throw new AssertionError("GET /api/weekly 缺少必要欄位: " + weeklyResp.body());
            }

            HttpResponse<String> csvResp = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/weekly/export?weekStart=" + lastWeek))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEqual(200, csvResp.statusCode(), "GET /api/weekly/export 應回傳 200");
            if (!csvResp.body().contains("熱量(kcal)") || !csvResp.body().contains("週平均")) {
                throw new AssertionError("GET /api/weekly/export CSV 內容異常: " + csvResp.body());
            }

            // 6. 驗證營養標示 OCR mode 與 AI 週報健檢端點 (/api/weekly/ai-review)
            String b4 = "B4";
            byte[] ocrBody = buildMultipartBodyWithMode(b4, expectedBytes, "飯只吃一半", "nutrition_label");
            HttpResponse<String> ocrResp = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/food/recognize"))
                            .header("Content-Type", "multipart/form-data; boundary=" + b4)
                            .POST(HttpRequest.BodyPublishers.ofByteArray(ocrBody))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEqual(200, ocrResp.statusCode(), "OCR mode 辨識應回傳 200");
            if (!ocrResp.body().contains("營養標示OCR")) {
                throw new AssertionError("OCR mode 未回傳預期結果: " + ocrResp.body());
            }

            HttpResponse<String> aiRevResp = client.send(
                    HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/weekly/ai-review?weekStart=" + lastWeek))
                            .POST(HttpRequest.BodyPublishers.noBody())
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEqual(200, aiRevResp.statusCode(), "POST /api/weekly/ai-review 應回傳 200");
            if (!aiRevResp.body().contains("86 / 100") || !aiRevResp.body().contains("炸豬排換烤雞腿")) {
                throw new AssertionError("POST /api/weekly/ai-review 回應異常: " + aiRevResp.body());
            }
        } finally {
            server.stop(0);
        }
    }

    private static byte[] buildMultipartBodyWithMode(
            String boundary, byte[] data, String note, String mode) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            String prefix = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"mode\"\r\n\r\n" + mode + "\r\n"
                    + "--" + boundary + "\r\nContent-Disposition: form-data; name=\"note\"\r\n\r\n" + note + "\r\n"
                    + "--" + boundary + "\r\nContent-Disposition: form-data; name=\"image\"; filename=\"label.png\"\r\n"
                    + "Content-Type: image/png\r\n\r\n";
            out.write(prefix.getBytes(StandardCharsets.UTF_8));
            out.write(data);
            out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            return out.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static byte[] buildMultipartBody(
            String boundary, String fieldName, String filename, String contentType, byte[] data) {
        return buildMultipartBodyWithNote(boundary, fieldName, filename, contentType, data, null);
    }

    private static byte[] buildMultipartBodyWithNote(
            String boundary, String fieldName, String filename, String contentType, byte[] data, String note) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (note != null) {
                String notePart = "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"note\"\r\n\r\n"
                        + note + "\r\n";
                out.write(notePart.getBytes(StandardCharsets.UTF_8));
            }
            String header = "--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"" + fieldName + "\"; filename=\"" + filename + "\"\r\n"
                    + "Content-Type: " + contentType + "\r\n\r\n";
            out.write(header.getBytes(StandardCharsets.UTF_8));
            out.write(data);
            out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            return out.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static void assertEqual(Object expected, Object actual, String message) {
        if (!expected.equals(actual)) {
            throw new AssertionError(message + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }
}
