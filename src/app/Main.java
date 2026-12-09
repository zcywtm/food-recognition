package app;

import app.config.EnvConfig;
import app.http.FoodHandler;
import app.http.NutritionHandler;
import app.repository.NutritionStorage;
import app.service.GeminiClient;
import app.service.NutritionService;
import app.ui.FitnessDesktopApp;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import javax.swing.SwingUtilities;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executors;

/**
 * 食物圖片辨識 HTTP 伺服器進入點（純 JDK 23 標準庫實作，零外部依賴）。
 */
public final class Main {

    public static void main(String[] args) {
        EnvConfig config = EnvConfig.load();
        String host = config.get("HOST", "127.0.0.1");
        int port = config.getInt("PORT", 8000);

        GeminiClient geminiClient = new GeminiClient(config);
        NutritionService nutritionService = new NutritionService(new NutritionStorage());
        if (List.of(args).contains("--seed-demo")) {
            int seeded = nutritionService.seedDemoData();
            System.out.println("已補齊 " + seeded + " 天範例假資料");
            return;
        }

        try {
            HttpServer server = startServer(host, port, geminiClient, nutritionService);
            System.out.printf("Food Image Recognition API (Java 23) 已啟動於 http://%s:%d%n", host, server.getAddress().getPort());
            System.out.printf("測試網頁請開啟：http://%s:%d/ui%n", host, server.getAddress().getPort());
            if (List.of(args).contains("--gui")) {
                SwingUtilities.invokeLater(() -> FitnessDesktopApp.launch(geminiClient, nutritionService));
            }
        } catch (IOException e) {
            System.err.println("無法啟動 HTTP 伺服器 (" + host + ":" + port + "): " + e.getMessage());
            System.exit(1);
        }
    }

    /**
     * 建立並啟動 HttpServer（保留三參數多載供既有測試呼叫）。
     */
    public static HttpServer startServer(String host, int port, GeminiClient geminiClient) throws IOException {
        return startServer(host, port, geminiClient, new NutritionService(new NutritionStorage()));
    }

    /**
     * 建立並啟動 HttpServer（抽取為獨立方法以便整合測試直接複用並指定 port=0）。
     */
    public static HttpServer startServer(
            String host, int port, GeminiClient geminiClient, NutritionService nutritionService) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(host, port), 0);
        NutritionHandler nutritionHandler = new NutritionHandler(nutritionService, geminiClient);
        server.createContext("/", Main::handleRoot);
        server.createContext("/ui", Main::handleUi);
        server.createContext("/food/recognize", new FoodHandler(geminiClient));
        server.createContext("/api/dashboard", nutritionHandler);
        server.createContext("/api/profile", nutritionHandler);
        server.createContext("/api/meals", nutritionHandler);
        server.createContext("/api/weekly", nutritionHandler);
        server.createContext("/api/weekly/export", nutritionHandler);
        server.createContext("/api/weekly/ai-review", nutritionHandler);
        server.createContext("/api/demo-data", nutritionHandler);
        // 使用 Java 21+ 虛擬執行緒處理每個 HTTP 請求，高併發阻塞 I/O（等待 Gemini API）時不佔用平台執行緒
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();
        return server;
    }

    private static void handleRoot(HttpExchange exchange) throws IOException {
        try {
            if (!"/".equals(exchange.getRequestURI().getPath())) {
                FoodHandler.sendJson(exchange, 404, "{\"detail\": \"Not Found\"}");
                return;
            }
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                FoodHandler.sendJson(exchange, 405, "{\"detail\": \"Method Not Allowed\"}");
                return;
            }
            FoodHandler.sendJson(exchange, 200, "{\"message\": \"Food Image Recognition API (Java 23) - 健康啟動 ✅\"}");
        } finally {
            exchange.close();
        }
    }

    private static void handleUi(HttpExchange exchange) throws IOException {
        try {
            if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
                FoodHandler.sendJson(exchange, 405, "{\"detail\": \"Method Not Allowed\"}");
                return;
            }
            Path htmlPath = resolveUiHtmlPath();
            if (htmlPath == null) {
                FoodHandler.sendJson(exchange, 404, "{\"detail\": \"找不到測試網頁 web/index.html\"}");
                return;
            }
            byte[] htmlBytes = Files.readAllBytes(htmlPath);
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, htmlBytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(htmlBytes);
            }
        } catch (IOException e) {
            FoodHandler.sendJson(exchange, 500, "{\"detail\": \"讀取測試網頁失敗: " + e.getMessage() + "\"}");
        } finally {
            exchange.close();
        }
    }

    // 同時檢查工作目錄與 java/ 子目錄，確保從專案根目錄或 java/ 啟動都能載入前端頁面
    private static Path resolveUiHtmlPath() {
        Path local = Path.of("web", "index.html");
        if (Files.isRegularFile(local)) {
            return local;
        }
        Path nested = Path.of("java", "web", "index.html");
        return Files.isRegularFile(nested) ? nested : null;
    }
}
