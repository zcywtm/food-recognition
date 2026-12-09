package app.http;

import app.model.NutritionModels.DailyDashboard;
import app.model.NutritionModels.UserProfile;
import app.model.NutritionModels.WeeklyAnalysis;
import app.repository.NutritionStorage;
import app.service.GeminiClient;
import app.service.NutritionService;
import app.util.JsonHelper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 提供 /api/dashboard、/api/profile 與 /api/meals 端點，讓前端網頁透過 Java 後端完成計算與儲存。
 */
public final class NutritionHandler implements HttpHandler {

    private final NutritionService nutritionService;
    private final GeminiClient geminiClient;

    public NutritionHandler(NutritionService nutritionService) {
        this(nutritionService, null);
    }

    public NutritionHandler(NutritionService nutritionService, GeminiClient geminiClient) {
        this.nutritionService = nutritionService;
        this.geminiClient = geminiClient;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String method = exchange.getRequestMethod().toUpperCase();
        try {
            if ("/api/weekly/export".equals(path)) {
                handleWeeklyCsvExport(method, exchange);
                return;
            }
            if ("/api/weekly/ai-review".equals(path)) {
                handleWeeklyAiReview(method, exchange);
                return;
            }
            Object responseObj = switch (path) {
                case "/api/dashboard" -> handleDashboard(method).toMap();
                case "/api/profile" -> handleProfile(method, exchange).toMap();
                case "/api/meals" -> handleMeals(method, exchange).toMap();
                case "/api/weekly" -> handleWeekly(method, exchange).toMap();
                case "/api/demo-data" -> handleDemoData(method);
                default -> null;
            };
            if (responseObj == null) {
                FoodHandler.sendJson(exchange, 404, "{\"detail\": \"Not Found\"}");
                return;
            }
            FoodHandler.sendJson(exchange, 200, JsonHelper.stringify(responseObj));
        } catch (UnsupportedOperationException e) {
            FoodHandler.sendJson(exchange, 405, "{\"detail\": " + JsonHelper.quote(e.getMessage()) + "}");
        } catch (IllegalArgumentException e) {
            FoodHandler.sendJson(exchange, 400, "{\"detail\": " + JsonHelper.quote(e.getMessage()) + "}");
        } catch (Exception e) {
            FoodHandler.sendJson(exchange, 500, "{\"detail\": " + JsonHelper.quote(e.getMessage()) + "}");
        } finally {
            exchange.close();
        }
    }

    private DailyDashboard handleDashboard(String method) {
        if (!"GET".equals(method)) {
            throw new UnsupportedOperationException("僅支援 GET 方法");
        }
        return nutritionService.getTodayDashboard();
    }

    private DailyDashboard handleProfile(String method, HttpExchange exchange) throws IOException {
        if ("GET".equals(method)) {
            return nutritionService.getTodayDashboard();
        }
        if (!"POST".equals(method)) {
            throw new UnsupportedOperationException("僅支援 GET / POST 方法");
        }
        Map<String, Object> body = readJsonBody(exchange);
        UserProfile profile = NutritionStorage.mapToProfile(body);
        return nutritionService.saveProfile(profile);
    }

    private DailyDashboard handleMeals(String method, HttpExchange exchange) throws IOException {
        if ("POST".equals(method)) {
            Map<String, Object> body = readJsonBody(exchange);
            return nutritionService.addMeal(
                    JsonHelper.asString(body.get("foodName"), "未命名餐點"),
                    JsonHelper.asDouble(body.get("multiplier"), 1.0),
                    JsonHelper.asInt(body.get("calories"), 0),
                    JsonHelper.asInt(body.get("proteinG"), 0),
                    JsonHelper.asInt(body.get("carbsG"), 0),
                    JsonHelper.asInt(body.get("fatG"), 0),
                    JsonHelper.asInt(body.get("fiberG"), 0)
            );
        }
        if ("PUT".equals(method)) {
            Map<String, Object> body = readJsonBody(exchange);
            return nutritionService.updateMeal(
                    JsonHelper.asString(body.get("id"), ""),
                    JsonHelper.asString(body.get("foodName"), ""),
                    JsonHelper.asDouble(body.get("multiplier"), 1.0),
                    JsonHelper.asInt(body.get("calories"), 0),
                    JsonHelper.asInt(body.get("proteinG"), 0),
                    JsonHelper.asInt(body.get("carbsG"), 0),
                    JsonHelper.asInt(body.get("fatG"), 0),
                    JsonHelper.asInt(body.get("fiberG"), 0)
            );
        }
        if ("DELETE".equals(method)) {
            String id = extractQueryParam(exchange.getRequestURI().getRawQuery(), "id");
            return (id != null && !id.isBlank())
                    ? nutritionService.deleteMeal(id)
                    : nutritionService.clearTodayMeals();
        }
        throw new UnsupportedOperationException("僅支援 POST / PUT / DELETE 方法");
    }

    private WeeklyAnalysis handleWeekly(String method, HttpExchange exchange) {
        if (!"GET".equals(method)) {
            throw new UnsupportedOperationException("僅支援 GET 方法");
        }
        return nutritionService.getWeeklyAnalysis(parseWeekDate(exchange));
    }

    private void handleWeeklyCsvExport(String method, HttpExchange exchange) throws IOException {
        if (!"GET".equals(method)) {
            throw new UnsupportedOperationException("僅支援 GET 方法");
        }
        LocalDate weekDate = parseWeekDate(exchange);
        LocalDate weekStart = weekDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        String csv = nutritionService.exportWeeklyCsv(weekDate);
        byte[] csvBytes = csv.getBytes(StandardCharsets.UTF_8);

        exchange.getResponseHeaders().set("Content-Type", "text/csv; charset=utf-8");
        exchange.getResponseHeaders().set("Content-Disposition",
                "attachment; filename=\"weekly-report-" + weekStart + ".csv\"");
        exchange.sendResponseHeaders(200, csvBytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(csvBytes);
        }
    }

    private void handleWeeklyAiReview(String method, HttpExchange exchange) throws IOException {
        if (!"POST".equals(method)) {
            throw new UnsupportedOperationException("僅支援 POST 方法");
        }
        if (geminiClient == null) {
            throw new IllegalStateException("GeminiClient 尚未設定，無法執行 AI 週報分析");
        }
        LocalDate weekDate = parseWeekDate(exchange);
        String reviewJson = nutritionService.generateWeeklyAiReview(weekDate, geminiClient);
        FoodHandler.sendJson(exchange, 200, "{\"review\": " + reviewJson + "}");
    }

    private LocalDate parseWeekDate(HttpExchange exchange) {
        String rawWeekStart = extractQueryParam(exchange.getRequestURI().getRawQuery(), "weekStart");
        if (rawWeekStart == null || rawWeekStart.isBlank()) {
            return LocalDate.now();
        }
        try {
            return LocalDate.parse(rawWeekStart.trim());
        } catch (Exception e) {
            throw new IllegalArgumentException("weekStart 日期格式須為 YYYY-MM-DD: " + rawWeekStart);
        }
    }

    private Map<String, Object> handleDemoData(String method) {
        if (!"POST".equals(method)) {
            throw new UnsupportedOperationException("僅支援 POST 方法");
        }
        int seededDays = nutritionService.seedDemoData();
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("seededDays", seededDays);
        res.put("dashboard", nutritionService.getTodayDashboard().toMap());
        res.put("weekly", nutritionService.getWeeklyAnalysis(LocalDate.now()).toMap());
        return res;
    }

    private Map<String, Object> readJsonBody(HttpExchange exchange) throws IOException {
        String raw = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        Map<String, Object> map = JsonHelper.asMap(JsonHelper.parse(raw));
        if (map == null) {
            throw new IllegalArgumentException("請求 Body 必須為 JSON 物件");
        }
        return map;
    }

    private String extractQueryParam(String rawQuery, String key) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return null;
        }
        for (String pair : rawQuery.split("&")) {
            String[] kv = pair.split("=", 2);
            if (kv.length == 2 && key.equals(kv[0])) {
                return URLDecoder.decode(kv[1], StandardCharsets.UTF_8);
            }
        }
        return null;
    }
}
