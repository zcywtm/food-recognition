# Java 23 + Google Gemini (食物熱量辨識與營養追蹤系統)

此目錄為 **純 JDK 23 標準庫實作（零外部依賴，不需 Maven 或 Gradle）**，包含完整的 MVC 分層架構，同時提供 **Web API + 前端測試網頁** 以及 **純 Java Swing 桌面視窗程式**。

## 專案結構
- `src/app/Main.java`：HTTP 伺服器進入點（虛擬執行緒 `HttpServer`，支援 `--gui` 同步開啟桌面視窗）
- `src/app/ui/FitnessDesktopApp.java`：純 Java Swing 桌面應用程式（與 Web 端共用同一套後端邏輯與本地資料）
- `src/app/model/NutritionModels.java`：個人資料、TDEE 目標、餐點紀錄與看板模型（Java Record）
- `src/app/repository/NutritionStorage.java`：本地 JSON 檔案持久化儲存層（保存於 `data/` 目錄）
- `src/app/service/NutritionService.java`：Mifflin-St Jeor BMR/TDEE 計算、營養拆算與動態飲食建議
- `src/app/service/GeminiClient.java`：呼叫 Gemini REST API（支援 `note` 熱量修正、`503` 重試與備援切換）
- `src/app/http/FoodHandler.java` & `NutritionHandler.java`：食物辨識與營養追蹤 API 路由
- `src/app/util/ImageCompressor.java`、`JsonHelper.java`：圖片自動壓縮與 JSON 工具
- `web/index.html`：精簡版瀏覽器介面（對應 `GET /ui`，呼叫 Java `/api/*`）
- `test/app/SmokeTest.java`：單元與本地端點整合測試

## 快速上手
1. 複製 `.env.example` 為 `.env`，填入有效的 `GOOGLE_API_KEY`。
2. 編譯全部程式碼（於 `java/` 目錄執行）：
   ```powershell
   javac -encoding UTF-8 -d out (Get-ChildItem -Path src -Recurse -Filter *.java).FullName
   ```
3. 啟動方式（一鍵啟動或指令啟動）：
   - **一鍵啟動網頁版（雙擊或執行）**：`start.bat`（自動編譯並開啟 `http://127.0.0.1:8000/ui`；若要同時開啟 Swing 視窗可執行 `start.bat --gui`）
   - **一鍵啟動純 Java Swing 桌面版**：`start-gui.bat`
   - **僅啟動網頁伺服器**：`java -cp out app.Main`（開啟瀏覽器 `http://127.0.0.1:8000/ui`）
   - **僅啟動純 Java Swing 桌面視窗**：`java -cp out app.ui.FitnessDesktopApp`
   - **同時啟動伺服器 + 桌面視窗**：`java -cp out app.Main --gui`
