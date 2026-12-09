package app.service;

import app.config.EnvConfig;
import app.util.JsonHelper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 透過 Java 內建 HttpClient 呼叫 Google Gemini REST API 進行食物圖片辨識。
 */
public class GeminiClient {

    private static final String API_URL_TEMPLATE =
            "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent";
    private static final int MAX_RETRIES_PER_MODEL = 2;
    private static final List<String> FALLBACK_MODELS = List.of(
            "gemini-3.5-flash-lite",
            "gemini-3.8-flash",
            "gemini-2.5-flash"
    );

    private static final String BASE_FOOD_RECOGNITION_PROMPT = """
            你是一位專業營養師，請辨識圖片中的食物並估算熱量與三大營養素，嚴格回傳純 JSON 物件（不要包含額外說明文字），格式如下：
            {
              "food_name": "整體餐點名稱",
              "calories_kcal": 650,
              "calories_range": {"min": 580, "max": 720},
              "macros": {"protein_g": 32, "carbs_g": 68, "fat_g": 24, "fiber_g": 6},
              "items": [
                {"name": "單項食材名稱", "portion": "估算份量（例如 1 碗約 200g）", "calories_kcal": 280}
              ],
              "portion_assumption": "說明估算基準與如何套用使用者補充說明",
              "confidence": "high | medium | low",
              "labels": [
                {"name": "食物分類標籤", "score": 0.95}
              ],
              "health_tips": "一句實用的飲食或減脂調整建議",
              "summary": "簡短中文總結餐點內容與估算熱量"
            }
            """;

    private static final String NUTRITION_LABEL_OCR_PROMPT = """
            你是一位食品營養標示 OCR 專家，請精準讀取圖片中的「營養標示表（Nutrition Facts）」數字（包含每一份量、本包裝含幾份、每份或每100g的熱量、蛋白質、碳水化合物、糖、脂肪、飽和脂肪、鈉）。
            若使用者未特別註明只吃幾份，預設依「整包/整瓶實際吃入總份數」或「單份清楚標示」進行換算，並嚴格回傳純 JSON 物件（不要額外文字）：
            {
              "food_name": "包裝食品名稱（或寫：營養標示解析）",
              "calories_kcal": 320,
              "calories_range": {"min": 320, "max": 320},
              "macros": {"protein_g": 12, "carbs_g": 38, "fat_g": 13, "fiber_g": 2},
              "items": [
                {"name": "營養標示換算（如：每份160kcal × 2份）", "portion": "整包裝 2 份", "calories_kcal": 320}
              ],
              "portion_assumption": "清楚寫出每份數值、本包裝份數與是否已依使用者補充說明乘除換算（含鈉含量與糖分）",
              "confidence": "high",
              "labels": [
                {"name": "營養標示OCR", "score": 0.99}
              ],
              "health_tips": "根據糖分、飽和脂肪或鈉含量給出一句實用提醒",
              "summary": "精準列出讀取到的熱量、三大營養素、糖與鈉含量"
            }
            """;

    private static final String WEEKLY_REVIEW_PROMPT = """
            你是一位專業健身營養師，請根據使用者過去一週的個人目標與每日餐點明細，給出具體、貼近台灣日常外食的週飲食健檢與下週換餐菜單建議，嚴格回傳純 JSON 物件：
            {
              "overall_score": "82 / 100",
              "highlights": ["本週做得好的具體項目1", "做得好的項目2"],
              "issues": ["本週需要調整的問題（點名具體餐別或食材，例如週四炸豬排脂肪偏高）"],
              "meal_swaps": ["具體換餐建議（例如：把 XX 換成 YY，可省下約幾大卡或增加幾克蛋白質）"],
              "next_week_plan": "下週執行重點總結（2~3句）"
            }
            """;

    private final String apiKey;
    private final String model;
    private final HttpClient httpClient;

    public GeminiClient(EnvConfig config) {
        this.apiKey = config.get("GOOGLE_API_KEY", "");
        // 預設採用低延遲的 gemini-3.5-flash-lite，避免舊樣板的佔位模型名稱導致 404
        this.model = config.get("GEMINI_MODEL", "gemini-3.5-flash-lite");
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    /**
     * 將圖片位元組編碼為 Base64 並發送至 Gemini generateContent 端點（無補充說明版本）。
     */
    public String analyzeImage(byte[] imageBytes, String mimeType) {
        return analyzeImage(imageBytes, mimeType, null);
    }

    /**
     * 結合圖片與使用者補充說明（例如「飯只吃一半」、「去皮」）進行熱量修正辨識。
     */
    public String analyzeImage(byte[] imageBytes, String mimeType, String note) {
        return analyzeImage(imageBytes, mimeType, note, "meal");
    }

    /**
     * 依指定辨識模式（meal=一般餐點 / nutrition_label=營養標示OCR）分析圖片與補充說明。
     */
    public String analyzeImage(byte[] imageBytes, String mimeType, String note, String mode) {
        validateApiKey();
        String requestPayload = buildRequestJson(imageBytes, mimeType, note, mode);
        HttpResponse<String> response = callWithFallback(requestPayload);
        return extractNormalizedResultJson(response.body());
    }

    /**
     * 忘記拍照時，僅憑使用者文字描述（例如「滷肉飯一碗加滷蛋，飯吃一半」）交由 Gemini 估算熱量與營養素。
     */
    public String analyzeText(String description) {
        return analyzeText(description, "meal");
    }

    public String analyzeText(String description, String mode) {
        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException("文字描述不可為空");
        }
        validateApiKey();
        String requestPayload = buildTextOnlyRequestJson(description, mode);
        HttpResponse<String> response = callWithFallback(requestPayload);
        return extractNormalizedResultJson(response.body());
    }

    /**
     * 將該週 7 天的個人目標與食物明細摘要送交 Gemini，產生深度飲食健檢與換餐建議 JSON。
     */
    public String analyzeWeeklyReview(String weeklyContextSummary) {
        validateApiKey();
        String prompt = WEEKLY_REVIEW_PROMPT + "\n以下是使用者本週目標與實際飲食明細：\n" + weeklyContextSummary;
        String payload = buildPureTextPayload(prompt);
        HttpResponse<String> response = callWithFallback(payload);
        return extractNormalizedResultJson(response.body());
    }

    // 先對主模型進行短暫退避重試，若仍因 503 高負載失敗再自動切換備援模型，降低使用者端失敗率
    private HttpResponse<String> callWithFallback(String requestPayload) {
        Set<String> candidates = new LinkedHashSet<>();
        candidates.add(this.model);
        candidates.addAll(FALLBACK_MODELS);

        HttpResponse<String> lastResponse = null;
        for (String candidateModel : new ArrayList<>(candidates)) {
            lastResponse = callModelWithRetry(candidateModel, requestPayload);
            if (lastResponse.statusCode() >= 200 && lastResponse.statusCode() < 300) {
                return lastResponse;
            }
            if (lastResponse.statusCode() != 503) {
                break; // 非高負載錯誤（例如 400/401/404）直接回報，避免無意義切換模型
            }
            System.err.println("模型 " + candidateModel + " 暫時高負載 (503)，嘗試切換備援模型...");
        }
        throw new IllegalStateException(
                "Gemini API 回傳錯誤狀態碼 " + lastResponse.statusCode() + "，回應內容: " + lastResponse.body());
    }

    private HttpResponse<String> callModelWithRetry(String targetModel, String requestPayload) {
        HttpRequest request = buildHttpRequest(targetModel, requestPayload);
        HttpResponse<String> response = sendRequest(request);
        for (int attempt = 1; attempt <= MAX_RETRIES_PER_MODEL && isRetryableStatus(response.statusCode()); attempt++) {
            sleepBackoff(attempt);
            response = sendRequest(request);
        }
        return response;
    }

    private boolean isRetryableStatus(int statusCode) {
        return statusCode == 503 || statusCode == 429;
    }

    private void sleepBackoff(int attempt) {
        try {
            Thread.sleep(attempt * 1000L);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等待 Gemini API 重試時執行緒被中斷", e);
        }
    }

    private void validateApiKey() {
        if (apiKey == null || apiKey.isBlank() || "your_google_api_key_here".equals(apiKey)) {
            throw new IllegalStateException("GOOGLE_API_KEY 未設定或仍為範例預設值，請於 .env 填入有效金鑰");
        }
    }

    private String buildRequestJson(byte[] imageBytes, String mimeType, String note, String mode) {
        // normalizedMimeType = 去除 Content-Type 參數（如 "; charset=..."），只保留純 MIME 類型給 Gemini
        String normalizedMimeType = normalizeMimeType(mimeType);
        String base64Image = Base64.getEncoder().encodeToString(imageBytes);
        String prompt = buildPromptWithNote(note, mode);

        return """
                {
                  "contents": [
                    {
                      "parts": [
                        {"text": %s},
                        {
                          "inline_data": {
                            "mime_type": %s,
                            "data": %s
                          }
                        }
                      ]
                    }
                  ],
                  "generationConfig": {
                    "responseMimeType": "application/json"
                  }
                }
                """.formatted(
                JsonHelper.quote(prompt),
                JsonHelper.quote(normalizedMimeType),
                JsonHelper.quote(base64Image)
        );
    }

    // 依 mode 切換一般估算或營養標示 OCR Prompt，並附加使用者補充說明修正條件
    private String buildPromptWithNote(String note, String mode) {
        String base = "nutrition_label".equalsIgnoreCase(mode)
                ? NUTRITION_LABEL_OCR_PROMPT
                : BASE_FOOD_RECOGNITION_PROMPT;
        if (note == null || note.isBlank()) {
            return base;
        }
        return base
                + "\n使用者補充說明：「" + note.trim() + "」\n"
                + "請務必依據上述補充說明修正最終熱量、營養素與份量（例如只吃1份、整包吃完、份量減半、去皮去油、無糖或多人分食），並在 portion_assumption 清楚註明換算方式。";
    }

    private String buildTextOnlyRequestJson(String description, String mode) {
        String base = "nutrition_label".equalsIgnoreCase(mode)
                ? NUTRITION_LABEL_OCR_PROMPT
                : BASE_FOOD_RECOGNITION_PROMPT;
        String prompt = base.replace("圖片中的食物", "下列文字描述的食物")
                + "\n使用者餐點或標示描述：「" + description.trim() + "」\n"
                + "請以台灣常見份量或標示內容基準進行估算，並在 portion_assumption 說明推估依據。";
        return buildPureTextPayload(prompt);
    }

    private String buildPureTextPayload(String prompt) {
        return """
                {
                  "contents": [
                    {
                      "parts": [
                        {"text": %s}
                      ]
                    }
                  ],
                  "generationConfig": {
                    "responseMimeType": "application/json"
                  }
                }
                """.formatted(JsonHelper.quote(prompt));
    }

    private String normalizeMimeType(String mimeType) {
        if (mimeType == null || mimeType.isBlank()) {
            return "image/jpeg";
        }
        int semicolon = mimeType.indexOf(';');
        return (semicolon > 0 ? mimeType.substring(0, semicolon) : mimeType).trim();
    }

    private HttpRequest buildHttpRequest(String targetModel, String requestPayload) {
        // 使用 x-goog-api-key 標頭傳遞金鑰，避免金鑰出現在 URL 或存取紀錄中
        String endpoint = API_URL_TEMPLATE.formatted(targetModel);
        return HttpRequest.newBuilder()
                .uri(URI.create(endpoint))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("x-goog-api-key", apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(requestPayload))
                .build();
    }

    private HttpResponse<String> sendRequest(HttpRequest request) {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("呼叫 Gemini API 時執行緒被中斷 (" + request.uri() + ")", e);
        } catch (IOException e) {
            throw new IllegalStateException("呼叫 Gemini API 網路連線失敗 (" + request.uri() + "): " + e.getMessage(), e);
        }
    }

    /**
     * 從 Gemini 回應取出 candidates[0].content.parts[0].text，驗證為合法 JSON 後直接內嵌至 result 欄位。
     */
    static String extractNormalizedResultJson(String geminiRawBody) {
        String modelText = extractCandidateText(geminiRawBody);
        String cleaned = stripMarkdownCodeFence(modelText);
        try {
            JsonHelper.parse(cleaned);
            return cleaned;
        } catch (IllegalArgumentException ignored) {
            // 若模型未回傳純 JSON，降級包裝成 {"text": ...}，確保 API 端點永遠回傳合法 JSON
            return "{\"text\": " + JsonHelper.quote(modelText) + "}";
        }
    }

    private static String extractCandidateText(String geminiRawBody) {
        Map<String, Object> root = JsonHelper.asMap(JsonHelper.parse(geminiRawBody));
        if (root == null) {
            throw new IllegalStateException("Gemini 回應根節點不是 JSON 物件");
        }
        List<Object> candidates = JsonHelper.asList(root.get("candidates"));
        if (candidates == null || candidates.isEmpty()) {
            throw new IllegalStateException("Gemini 未回傳任何 candidates，原始回應: " + geminiRawBody);
        }
        Map<String, Object> firstCandidate = JsonHelper.asMap(candidates.get(0));
        Map<String, Object> content = firstCandidate != null ? JsonHelper.asMap(firstCandidate.get("content")) : null;
        List<Object> parts = content != null ? JsonHelper.asList(content.get("parts")) : null;
        if (parts == null || parts.isEmpty()) {
            throw new IllegalStateException("Gemini candidate 缺少 content.parts，原始回應: " + geminiRawBody);
        }
        Map<String, Object> firstPart = JsonHelper.asMap(parts.get(0));
        Object textObj = firstPart != null ? firstPart.get("text") : null;
        if (!(textObj instanceof String text) || text.isBlank()) {
            throw new IllegalStateException("Gemini 回傳的 text 欄位為空，原始回應: " + geminiRawBody);
        }
        return text;
    }

    private static String stripMarkdownCodeFence(String text) {
        String trimmed = text.trim();
        if (trimmed.startsWith("```")) {
            int firstNewline = trimmed.indexOf('\n');
            int lastFence = trimmed.lastIndexOf("```");
            if (firstNewline > 0 && lastFence > firstNewline) {
                return trimmed.substring(firstNewline + 1, lastFence).trim();
            }
        }
        return trimmed;
    }
}
