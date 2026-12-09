package app.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * 負責讀取系統環境變數與 .env 設定檔。
 * 優先序：系統環境變數 > 工作目錄或上層目錄的 .env 檔案 > 預設值。
 */
public final class EnvConfig {

    // 儲存從 .env 檔案解析出的鍵值對（envFileValues = .env 設定快取）
    private final Map<String, String> envFileValues;

    private EnvConfig(Map<String, String> envFileValues) {
        this.envFileValues = envFileValues;
    }

    /**
     * 載入 .env 設定檔（若檔案不存在則不拋錯，僅回傳空設定，改由系統環境變數讀取）。
     */
    public static EnvConfig load() {
        Map<String, String> values = new HashMap<>();
        Path envPath = resolveEnvPath();
        if (envPath != null) {
            parseEnvFile(envPath, values);
        }
        return new EnvConfig(values);
    }

    /**
     * 取得設定值，若未設定則回傳預設值。
     */
    public String get(String key, String defaultValue) {
        String sysVal = System.getenv(key);
        if (sysVal != null && !sysVal.isBlank()) {
            return sysVal.trim();
        }
        String fileVal = envFileValues.get(key);
        if (fileVal != null && !fileVal.isBlank()) {
            return fileVal.trim();
        }
        return defaultValue;
    }

    public int getInt(String key, int defaultValue) {
        String raw = get(key, "");
        if (raw.isEmpty()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("環境變數 " + key + " 不是有效的整數: " + raw, e);
        }
    }

    // 同時檢查當前目錄與上層目錄，讓使用者從專案根目錄或 java/ 目錄啟動都能找到 .env
    private static Path resolveEnvPath() {
        Path local = Path.of(".env");
        if (Files.isRegularFile(local)) {
            return local;
        }
        Path parent = Path.of("..", ".env");
        if (Files.isRegularFile(parent)) {
            return parent;
        }
        return null;
    }

    private static void parseEnvFile(Path path, Map<String, String> target) {
        try {
            for (String line : Files.readAllLines(path, StandardCharsets.UTF_8)) {
                parseLine(line, target);
            }
        } catch (IOException e) {
            throw new IllegalStateException("讀取 .env 設定檔失敗 (" + path + "): " + e.getMessage(), e);
        }
    }

    private static void parseLine(String rawLine, Map<String, String> target) {
        String line = rawLine.trim();
        if (line.isEmpty() || line.startsWith("#")) {
            return;
        }
        int eqIndex = line.indexOf('=');
        if (eqIndex <= 0) {
            return;
        }
        String key = line.substring(0, eqIndex).trim();
        String value = stripQuotes(line.substring(eqIndex + 1).trim());
        target.put(key, value);
    }

    // 去除成對的單引號或雙引號，避免使用者照抄 .env.example 的引號導致金鑰或模型名稱錯誤
    private static String stripQuotes(String value) {
        if (value.length() >= 2) {
            char first = value.charAt(0);
            char last = value.charAt(value.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return value.substring(1, value.length() - 1);
            }
        }
        return value;
    }
}
