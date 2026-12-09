package app.repository;

import app.model.NutritionModels.MealLogEntry;
import app.model.NutritionModels.UserProfile;
import app.util.JsonHelper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

/**
 * 純 Java 本地 JSON 檔案儲存層（不依賴外部資料庫，同時供 Web API 與 Swing 桌面端共用）。
 */
public class NutritionStorage {

    private final Path dataDir;
    // 使用鎖確保虛擬執行緒併發讀寫檔案時不會造成內容錯亂或遺失更新
    private final ReentrantLock ioLock = new ReentrantLock();

    public NutritionStorage() {
        this(resolveDefaultDataDir());
    }

    public NutritionStorage(Path dataDir) {
        this.dataDir = dataDir;
    }

    public Optional<UserProfile> loadProfile() {
        ioLock.lock();
        try {
            Path file = dataDir.resolve("profile.json");
            if (!Files.isRegularFile(file)) {
                return Optional.empty();
            }
            String json = Files.readString(file, StandardCharsets.UTF_8);
            Map<String, Object> map = JsonHelper.asMap(JsonHelper.parse(json));
            return Optional.ofNullable(map).map(NutritionStorage::mapToProfile);
        } catch (Exception e) {
            throw new IllegalStateException("讀取個人目標設定檔失敗: " + e.getMessage(), e);
        } finally {
            ioLock.unlock();
        }
    }

    public void saveProfile(UserProfile profile) {
        ioLock.lock();
        try {
            Files.createDirectories(dataDir);
            Path file = dataDir.resolve("profile.json");
            Files.writeString(file, JsonHelper.stringify(profile.toMap()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("寫入個人目標設定檔失敗: " + e.getMessage(), e);
        } finally {
            ioLock.unlock();
        }
    }

    public List<MealLogEntry> loadMeals(LocalDate date) {
        ioLock.lock();
        try {
            Path file = mealsFileForDate(date);
            if (!Files.isRegularFile(file)) {
                return new ArrayList<>();
            }
            String json = Files.readString(file, StandardCharsets.UTF_8);
            List<Object> list = JsonHelper.asList(JsonHelper.parse(json));
            List<MealLogEntry> result = new ArrayList<>();
            if (list != null) {
                for (Object item : list) {
                    Map<String, Object> m = JsonHelper.asMap(item);
                    if (m != null) {
                        result.add(mapToMeal(m));
                    }
                }
            }
            return result;
        } catch (Exception e) {
            throw new IllegalStateException("讀取每日飲食紀錄失敗 (" + date + "): " + e.getMessage(), e);
        } finally {
            ioLock.unlock();
        }
    }

    public void saveMeals(LocalDate date, List<MealLogEntry> meals) {
        ioLock.lock();
        try {
            Files.createDirectories(dataDir);
            List<Map<String, Object>> serialized = meals.stream().map(MealLogEntry::toMap).toList();
            Files.writeString(mealsFileForDate(date), JsonHelper.stringify(serialized), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("儲存每日飲食紀錄失敗 (" + date + "): " + e.getMessage(), e);
        } finally {
            ioLock.unlock();
        }
    }

    /**
     * 檢查指定日期是否已存在紀錄檔案，避免產生假資料時覆蓋使用者既有的真實紀錄。
     */
    public boolean hasMealsFile(LocalDate date) {
        ioLock.lock();
        try {
            return Files.isRegularFile(mealsFileForDate(date));
        } finally {
            ioLock.unlock();
        }
    }

    /**
     * 掃描資料目錄中所有 meals-YYYY-MM-DD.json 檔案，回傳所有有紀錄的日期清單。
     */
    public List<LocalDate> listAvailableMealDates() {
        ioLock.lock();
        try {
            if (!Files.isDirectory(dataDir)) {
                return List.of();
            }
            List<LocalDate> dates = new ArrayList<>();
            try (Stream<Path> files = Files.list(dataDir)) {
                files.map(p -> p.getFileName().toString())
                        .filter(name -> name.startsWith("meals-") && name.endsWith(".json"))
                        .forEach(name -> parseDateSafely(name, dates));
            }
            return dates;
        } catch (IOException e) {
            throw new IllegalStateException("掃描歷史飲食紀錄目錄失敗: " + e.getMessage(), e);
        } finally {
            ioLock.unlock();
        }
    }

    private void parseDateSafely(String fileName, List<LocalDate> target) {
        try {
            String rawDate = fileName.substring("meals-".length(), fileName.length() - ".json".length());
            target.add(LocalDate.parse(rawDate));
        } catch (Exception ignored) {
            // 略過不符合日期格式的檔案，避免單一異常檔案影響週次清單讀取
        }
    }

    private Path mealsFileForDate(LocalDate date) {
        return dataDir.resolve("meals-" + date + ".json");
    }

    // 同時相容從專案根目錄或 java/ 目錄啟動的執行路徑
    private static Path resolveDefaultDataDir() {
        if (Files.isDirectory(Path.of("java", "web"))) {
            return Path.of("java", "data");
        }
        return Path.of("data");
    }

    public static UserProfile mapToProfile(Map<String, Object> map) {
        return new UserProfile(
                JsonHelper.asString(map.get("gender"), "male"),
                JsonHelper.asInt(map.get("age"), 25),
                JsonHelper.asDouble(map.get("heightCm"), 170.0),
                JsonHelper.asDouble(map.get("weightKg"), 65.0),
                JsonHelper.asDouble(map.get("activityFactor"), 1.55),
                JsonHelper.asString(map.get("goal"), "maintain")
        );
    }

    public static MealLogEntry mapToMeal(Map<String, Object> map) {
        return new MealLogEntry(
                JsonHelper.asString(map.get("id"), ""),
                JsonHelper.asString(map.get("foodName"), "未命名餐點"),
                JsonHelper.asDouble(map.get("multiplier"), 1.0),
                JsonHelper.asString(map.get("time"), "00:00"),
                JsonHelper.asInt(map.get("calories"), 0),
                JsonHelper.asInt(map.get("proteinG"), 0),
                JsonHelper.asInt(map.get("carbsG"), 0),
                JsonHelper.asInt(map.get("fatG"), 0),
                JsonHelper.asInt(map.get("fiberG"), 0)
        );
    }
}
