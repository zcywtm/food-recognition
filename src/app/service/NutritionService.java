package app.service;

import app.model.NutritionModels.DailyBreakdown;
import app.model.NutritionModels.DailyDashboard;
import app.model.NutritionModels.IntakeTotals;
import app.model.NutritionModels.MealLogEntry;
import app.model.NutritionModels.NutritionTargets;
import app.model.NutritionModels.UserProfile;
import app.model.NutritionModels.WeeklyAnalysis;
import app.repository.NutritionStorage;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 營養計算與每日飲食追蹤核心服務層（所有 TDEE 計算、紀錄讀寫與建議邏輯皆於 Java 端執行）。
 */
public class NutritionService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm");
    private final NutritionStorage storage;

    public NutritionService(NutritionStorage storage) {
        this.storage = storage;
    }

    public DailyDashboard getTodayDashboard() {
        return getDashboard(LocalDate.now());
    }

    public DailyDashboard getDashboard(LocalDate date) {
        UserProfile profile = storage.loadProfile().orElse(null);
        List<MealLogEntry> meals = storage.loadMeals(date);
        IntakeTotals intake = sumIntake(meals);

        if (profile == null) {
            return new DailyDashboard(date.toString(), null, null, intake, meals, List.of());
        }
        NutritionTargets targets = calculateTargets(profile);
        List<String> advice = buildAdvice(profile, targets, intake);
        return new DailyDashboard(date.toString(), profile, targets, intake, meals, advice);
    }

    public DailyDashboard saveProfile(UserProfile profile) {
        validateProfile(profile);
        storage.saveProfile(profile);
        return getTodayDashboard();
    }

    public DailyDashboard addMeal(
            String foodName, double multiplier, int baseCalories,
            int baseProteinG, int baseCarbsG, int baseFatG, int baseFiberG) {
        if (multiplier <= 0 || multiplier > 20) {
            throw new IllegalArgumentException("份量倍率必須介於 0 與 20 之間");
        }
        LocalDate today = LocalDate.now();
        List<MealLogEntry> meals = storage.loadMeals(today);
        MealLogEntry entry = new MealLogEntry(
                UUID.randomUUID().toString().substring(0, 8),
                (foodName == null || foodName.isBlank()) ? "未命名餐點" : foodName.trim(),
                multiplier,
                LocalTime.now().format(TIME_FMT),
                (int) Math.round(Math.max(0, baseCalories) * multiplier),
                (int) Math.round(Math.max(0, baseProteinG) * multiplier),
                (int) Math.round(Math.max(0, baseCarbsG) * multiplier),
                (int) Math.round(Math.max(0, baseFatG) * multiplier),
                (int) Math.round(Math.max(0, baseFiberG) * multiplier)
        );
        meals.add(0, entry);
        storage.saveMeals(today, meals);
        return getDashboard(today);
    }

    /**
     * 依紀錄 ID 修改今日指定餐點的名稱、倍率與營養素數值（直接套用修改後的數值）。
     */
    public DailyDashboard updateMeal(
            String id, String foodName, double multiplier,
            int calories, int proteinG, int carbsG, int fatG, int fiberG) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("修改餐點時必須提供有效的 id");
        }
        if (multiplier <= 0 || multiplier > 20) {
            throw new IllegalArgumentException("份量倍率必須介於 0 與 20 之間");
        }
        LocalDate today = LocalDate.now();
        List<MealLogEntry> meals = storage.loadMeals(today);
        boolean found = false;
        for (int i = 0; i < meals.size(); i++) {
            MealLogEntry old = meals.get(i);
            if (old.id().equals(id)) {
                meals.set(i, new MealLogEntry(
                        old.id(),
                        (foodName == null || foodName.isBlank()) ? old.foodName() : foodName.trim(),
                        multiplier,
                        old.time(),
                        Math.max(0, calories),
                        Math.max(0, proteinG),
                        Math.max(0, carbsG),
                        Math.max(0, fatG),
                        Math.max(0, fiberG)
                ));
                found = true;
                break;
            }
        }
        if (!found) {
            throw new IllegalArgumentException("找不到指定餐點紀錄 (id=" + id + ")");
        }
        storage.saveMeals(today, meals);
        return getDashboard(today);
    }

    public DailyDashboard deleteMeal(String id) {
        LocalDate today = LocalDate.now();
        List<MealLogEntry> meals = storage.loadMeals(today);
        meals.removeIf(item -> item.id().equals(id));
        storage.saveMeals(today, meals);
        return getDashboard(today);
    }

    public DailyDashboard clearTodayMeals() {
        LocalDate today = LocalDate.now();
        storage.saveMeals(today, List.of());
        return getDashboard(today);
    }

    /**
     * 採用 Mifflin-St Jeor 公式計算 BMR 與 TDEE，並依健身目標拆算每日營養素目標。
     */
    public NutritionTargets calculateTargets(UserProfile profile) {
        validateProfile(profile);
        int genderOffset = "male".equalsIgnoreCase(profile.gender()) ? 5 : -161;
        int bmr = (int) Math.round(10 * profile.weightKg() + 6.25 * profile.heightCm() - 5 * profile.age() + genderOffset);
        int tdee = (int) Math.round(bmr * profile.activityFactor());

        int delta = switch (profile.goal()) {
            case "cut" -> -400;
            case "bulk" -> 300;
            default -> 0;
        };
        // 設定熱量下限不低於 BMR 與 1200 kcal，避免過度節食造成肌肉流失
        int minSafeCalories = Math.max(1200, bmr);
        int calories = Math.max(minSafeCalories, tdee + delta);

        double proteinPerKg = "maintain".equals(profile.goal()) ? 1.6 : 1.9;
        int proteinG = (int) Math.round(profile.weightKg() * proteinPerKg);
        int fatG = (int) Math.round((calories * 0.25) / 9.0);
        int carbsG = Math.max(50, (int) Math.round((calories - proteinG * 4.0 - fatG * 9.0) / 4.0));
        int fiberG = Math.max(20, (int) Math.round((calories / 1000.0) * 14.0));

        return new NutritionTargets(bmr, tdee, calories, proteinG, carbsG, fatG, fiberG);
    }

    public IntakeTotals sumIntake(List<MealLogEntry> meals) {
        int cal = 0, prot = 0, carbs = 0, fat = 0, fiber = 0;
        for (MealLogEntry meal : meals) {
            cal += meal.calories();
            prot += meal.proteinG();
            carbs += meal.carbsG();
            fat += meal.fatG();
            fiber += meal.fiberG();
        }
        return new IntakeTotals(cal, prot, carbs, fat, fiber);
    }

    /**
     * 比對目標與當日累積攝取量，動態生成具體可執行的中文飲食建議。
     */
    public List<String> buildAdvice(UserProfile profile, NutritionTargets targets, IntakeTotals intake) {
        List<String> tips = new ArrayList<>();
        if (intake.calories() == 0) {
            tips.add(String.format("今天尚未記錄飲食，目標為 %d kcal（蛋白質 %dg），建議優先記錄高蛋白餐點。",
                    targets.calories(), targets.proteinG()));
            return tips;
        }

        int remCal = targets.calories() - intake.calories();
        int pct = (int) Math.round((intake.calories() * 100.0) / Math.max(1, targets.calories()));
        tips.add(remCal >= 0
                ? String.format("今日熱量剩餘 %d kcal（已達目標 %d%%）。", remCal, pct)
                : String.format("今日熱量已超出目標 %d kcal，下一餐建議改以清爽蔬菜與低脂蛋白質為主。", Math.abs(remCal)));

        appendMacroAdvice(profile, targets, intake, remCal, tips);
        return tips;
    }

    private void appendMacroAdvice(
            UserProfile profile, NutritionTargets targets, IntakeTotals intake, int remCal, List<String> tips) {
        int remProt = targets.proteinG() - intake.proteinG();
        if (remProt > 15) {
            tips.add(String.format("蛋白質還差 %dg，可補充雞胸肉 120g、無糖豆漿、希臘優格或 2 顆水煮蛋。", remProt));
        } else if (remProt <= 0) {
            tips.add("今日蛋白質已達標，維持肌肉合成的攝取量非常理想！");
        }

        int remFat = targets.fatG() - intake.fatG();
        int remCarbs = targets.carbsG() - intake.carbsG();
        if (remFat < -8) {
            tips.add(String.format("脂肪已超出 %dg，請避開炸物、肥肉、起司與濃稠醬料。", Math.abs(remFat)));
        } else if (remCarbs < -20 && "cut".equals(profile.goal())) {
            tips.add(String.format("碳水化合物超出 %dg，減脂期下餐可把白飯或麵食減半。", Math.abs(remCarbs)));
        } else if (remCarbs > 40 && remCal > 250) {
            tips.add(String.format("還有 %dg 碳水額度，運動前後可搭配地瓜、燕麥或香蕉補充能量。", remCarbs));
        }

        int remFiber = targets.fiberG() - intake.fiberG();
        if (remFiber > 8) {
            tips.add(String.format("膳食纖維尚缺 %dg，記得多攝取深綠色蔬菜、菇類或芭樂等高纖水果。", remFiber));
        }
    }

    private void validateProfile(UserProfile p) {
        if (p == null) {
            throw new IllegalArgumentException("個人資料不可為空");
        }
        if (p.age() < 10 || p.age() > 110) {
            throw new IllegalArgumentException("年齡必須介於 10 至 110 歲之間");
        }
        if (p.heightCm() < 90 || p.heightCm() > 250) {
            throw new IllegalArgumentException("身高必須介於 90 至 250 cm 之間");
        }
        if (p.weightKg() < 25 || p.weightKg() > 300) {
            throw new IllegalArgumentException("體重必須介於 25 至 300 kg 之間");
        }
        if (p.activityFactor() < 1.0 || p.activityFactor() > 2.5) {
            throw new IllegalArgumentException("活動係數必須介於 1.0 至 2.5 之間");
        }
    }

    /**
     * 依指定日期所在的週一至週日彙整週分析統計、每日達標狀態與週建議。
     */
    public WeeklyAnalysis getWeeklyAnalysis(LocalDate anyDateInWeek) {
        LocalDate weekStart = anyDateInWeek.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate weekEnd = weekStart.plusDays(6);
        UserProfile profile = storage.loadProfile().orElse(null);
        NutritionTargets targets = profile != null ? calculateTargets(profile) : null;
        int targetCal = targets != null ? targets.calories() : 0;

        List<DailyBreakdown> days = buildWeekDays(weekStart, targetCal);
        List<String> availableWeeks = collectAvailableWeeks(weekStart);

        int activeDays = 0, totalCal = 0, sumProt = 0, sumCarbs = 0, sumFat = 0, sumFiber = 0, adherenceDays = 0;
        for (DailyBreakdown day : days) {
            if (day.mealCount() > 0) {
                activeDays++;
                totalCal += day.calories();
                sumProt += day.proteinG();
                sumCarbs += day.carbsG();
                sumFat += day.fatG();
                sumFiber += day.fiberG();
                if (day.onTarget()) adherenceDays++;
            }
        }
        int avgCal = activeDays > 0 ? Math.round((float) totalCal / activeDays) : 0;
        int avgProt = activeDays > 0 ? Math.round((float) sumProt / activeDays) : 0;
        int avgCarbs = activeDays > 0 ? Math.round((float) sumCarbs / activeDays) : 0;
        int avgFat = activeDays > 0 ? Math.round((float) sumFat / activeDays) : 0;
        int avgFiber = activeDays > 0 ? Math.round((float) sumFiber / activeDays) : 0;

        List<String> advice = buildWeeklyAdvice(targets, activeDays, avgCal, avgProt, avgFat, adherenceDays);
        return new WeeklyAnalysis(
                weekStart.toString(), weekEnd.toString(), availableWeeks,
                activeDays, avgCal, avgProt, avgCarbs, avgFat, avgFiber,
                totalCal, targetCal, adherenceDays, days, advice);
    }

    private List<DailyBreakdown> buildWeekDays(LocalDate weekStart, int targetCal) {
        String[] dayNames = {"週一", "週二", "週三", "週四", "週五", "週六", "週日"};
        List<DailyBreakdown> list = new ArrayList<>(7);
        for (int i = 0; i < 7; i++) {
            LocalDate date = weekStart.plusDays(i);
            List<MealLogEntry> meals = storage.loadMeals(date);
            IntakeTotals intake = sumIntake(meals);
            boolean onTarget = !meals.isEmpty() && targetCal > 0
                    && intake.calories() >= Math.round(targetCal * 0.85)
                    && intake.calories() <= Math.round(targetCal * 1.15);
            list.add(new DailyBreakdown(
                    date.toString(), dayNames[i],
                    intake.calories(), intake.proteinG(), intake.carbsG(), intake.fatG(), intake.fiberG(),
                    meals.size(), onTarget));
        }
        return list;
    }

    private List<String> collectAvailableWeeks(LocalDate selectedWeekStart) {
        Set<LocalDate> mondays = new LinkedHashSet<>();
        mondays.add(LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)));
        mondays.add(selectedWeekStart);
        for (LocalDate date : storage.listAvailableMealDates()) {
            mondays.add(date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)));
        }
        return mondays.stream()
                .sorted(Comparator.reverseOrder())
                .map(LocalDate::toString)
                .toList();
    }

    private List<String> buildWeeklyAdvice(
            NutritionTargets targets, int activeDays, int avgCal, int avgProt, int avgFat, int adherenceDays) {
        List<String> tips = new ArrayList<>();
        if (activeDays == 0) {
            tips.add("本週尚無飲食紀錄，可先點擊「載入範例假資料」或上傳餐點照片體驗週趨勢分析。");
            return tips;
        }
        if (targets == null) {
            tips.add(String.format("本週共記錄 %d 天，日均攝取 %d kcal；請先設定個人資訊以啟用目標達標分析。", activeDays, avgCal));
            return tips;
        }
        tips.add(String.format("本週共記錄 %d 天，其中 %d 天落於目標熱量 ±15%% 區間內，日均攝取 %d kcal（目標 %d kcal）。",
                activeDays, adherenceDays, avgCal, targets.calories()));

        int calDiff = avgCal - targets.calories();
        if (calDiff > 150) {
            tips.add(String.format("日均熱量高於目標 %d kcal，建議週末聚餐減少含糖飲料與油炸主菜。", calDiff));
        } else if (calDiff < -200) {
            tips.add(String.format("日均熱量低於目標 %d kcal，注意避免熱量赤字過大導致基礎代謝下降。", Math.abs(calDiff)));
        } else {
            tips.add("本週整體熱量控制相當穩定，繼續保持目前的飲食節奏！");
        }

        if (avgProt < targets.proteinG() - 15) {
            tips.add(String.format("日均蛋白質 %dg 低於目標 %dg，下週建議每餐優先補足豆魚蛋肉類。", avgProt, targets.proteinG()));
        }
        if (avgFat > targets.fatG() + 12) {
            tips.add(String.format("日均脂肪 %dg 偏高（目標 %dg），可改選清蒸、水煮或滷製主菜。", avgFat, targets.fatG()));
        }
        return tips;
    }

    /**
     * 為過去 2 週與本週前段產生不覆蓋既有檔案的範例假資料，方便立即展示週分析下拉切換。
     */
    public int seedDemoData() {
        if (storage.loadProfile().isEmpty()) {
            storage.saveProfile(new UserProfile("male", 25, 172, 68, 1.55, "cut"));
        }
        LocalDate today = LocalDate.now();
        LocalDate start = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(2);
        int seededDays = 0;

        // 僅寫入尚無紀錄檔的日期，確保不會覆蓋使用者自己實測加入的餐點
        for (LocalDate d = start; d.isBefore(today); d = d.plusDays(1)) {
            if (!storage.hasMealsFile(d)) {
                storage.saveMeals(d, createSampleMealsForDay(d));
                seededDays++;
            }
        }
        return seededDays;
    }

    private List<MealLogEntry> createSampleMealsForDay(LocalDate date) {
        int pattern = Math.abs(date.getDayOfYear()) % 5;
        return switch (pattern) {
            case 0 -> List.of(
                    sampleMeal("08:15", "無糖豆漿＋水煮蛋兩顆", 290, 22, 12, 16, 2),
                    sampleMeal("12:20", "舒肥雞胸肉健康餐盒", 560, 44, 62, 13, 8),
                    sampleMeal("19:00", "清蒸鮭魚＋燙青菜＋半碗糙米", 610, 38, 48, 26, 7),
                    sampleMeal("21:10", "乳清蛋白飲＋香蕉一根", 230, 26, 27, 2, 3)
            );
            case 1 -> List.of(
                    sampleMeal("08:30", "燕麥優格杯＋藍莓", 340, 16, 48, 8, 6),
                    sampleMeal("12:40", "滷雞腿便當（飯只吃一半）", 710, 34, 68, 30, 5),
                    sampleMeal("18:45", "牛肉蔬菜清湯麵（少湯）", 590, 32, 66, 18, 5)
            );
            case 2 -> List.of(
                    sampleMeal("09:00", "烤地瓜＋黑咖啡＋茶葉蛋", 280, 10, 44, 6, 5),
                    sampleMeal("13:00", "韓式泡菜豆腐鍋（兩人分食）", 520, 28, 36, 26, 5),
                    sampleMeal("19:20", "香煎雞腿排溫沙拉", 620, 42, 34, 32, 9),
                    sampleMeal("20:50", "無糖希臘優格", 150, 15, 8, 5, 0)
            );
            case 3 -> List.of(
                    sampleMeal("08:10", "鮪魚全麥吐司＋無糖拿鐵", 410, 24, 42, 14, 4),
                    sampleMeal("12:15", "照燒雞胸波奇碗", 640, 40, 74, 18, 7),
                    sampleMeal("19:30", "日式炸豬排定食（聚餐日）", 960, 38, 92, 46, 4)
            );
            default -> List.of(
                    sampleMeal("08:40", "香蕉高蛋白奶昔", 320, 28, 38, 6, 4),
                    sampleMeal("12:30", "蒜泥白肉＋五穀飯＋炒青菜", 670, 32, 64, 28, 7),
                    sampleMeal("18:50", "鹽烤鯖魚＋豆腐味增湯＋小碗飯", 580, 35, 50, 24, 5)
            );
        };
    }

    private MealLogEntry sampleMeal(
            String time, String name, int cal, int prot, int carbs, int fat, int fiber) {
        return new MealLogEntry(
                UUID.randomUUID().toString().substring(0, 8),
                name, 1.0, time, cal, prot, carbs, fat, fiber);
    }

    /**
     * 匯出指定週次的 CSV 報表（含 UTF-8 BOM，讓 Windows Excel 直接開啟不亂碼）。
     */
    public String exportWeeklyCsv(LocalDate anyDateInWeek) {
        WeeklyAnalysis w = getWeeklyAnalysis(anyDateInWeek);
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF');
        sb.append("日期,星期,餐數,熱量(kcal),蛋白質(g),碳水化合物(g),脂肪(g),膳食纖維(g),熱量目標(kcal),是否達標\n");

        int totalMeals = 0;
        for (DailyBreakdown d : w.days()) {
            totalMeals += d.mealCount();
            String status = d.mealCount() == 0 ? "無紀錄" : (d.onTarget() ? "達標" : "偏離");
            sb.append(escapeCsv(d.date())).append(',')
                    .append(escapeCsv(d.dayLabel())).append(',')
                    .append(d.mealCount()).append(',')
                    .append(d.calories()).append(',')
                    .append(d.proteinG()).append(',')
                    .append(d.carbsG()).append(',')
                    .append(d.fatG()).append(',')
                    .append(d.fiberG()).append(',')
                    .append(w.targetCalories()).append(',')
                    .append(escapeCsv(status)).append('\n');
        }

        sb.append(escapeCsv("週平均(依" + w.activeDays() + "天)")).append(",-,")
                .append(totalMeals).append(',')
                .append(w.avgCalories()).append(',')
                .append(w.avgProteinG()).append(',')
                .append(w.avgCarbsG()).append(',')
                .append(w.avgFatG()).append(',')
                .append(w.avgFiberG()).append(',')
                .append(w.targetCalories()).append(',')
                .append(escapeCsv("達標" + w.adherenceDays() + "天")).append('\n');
        return sb.toString();
    }

    private String escapeCsv(String value) {
        if (value == null) {
            return "";
        }
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    /**
     * 彙整指定週次的個人目標與每日餐點明細，交由 Gemini 產出深度健檢與具體換餐建議 JSON。
     */
    public String generateWeeklyAiReview(LocalDate anyDateInWeek, GeminiClient geminiClient) {
        String context = buildWeeklyAiContext(anyDateInWeek);
        return geminiClient.analyzeWeeklyReview(context);
    }

    public String buildWeeklyAiContext(LocalDate anyDateInWeek) {
        LocalDate weekStart = anyDateInWeek.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        WeeklyAnalysis w = getWeeklyAnalysis(weekStart);
        if (w.activeDays() == 0) {
            throw new IllegalArgumentException("本週尚無任何飲食紀錄，無法進行 AI 週報分析");
        }
        UserProfile profile = storage.loadProfile().orElse(null);
        NutritionTargets targets = profile != null ? calculateTargets(profile) : null;

        StringBuilder sb = new StringBuilder();
        sb.append(String.format("週期：%s ~ %s（有紀錄 %d 天）%n", w.weekStart(), w.weekEnd(), w.activeDays()));
        if (targets != null && profile != null) {
            sb.append(String.format("個人目標(%s)：每日熱量 %d kcal / 蛋白質 %dg / 碳水 %dg / 脂肪 %dg%n",
                    profile.goal(), targets.calories(), targets.proteinG(), targets.carbsG(), targets.fatG()));
        }
        sb.append(String.format("本週日均攝取：熱量 %d kcal / 蛋白質 %dg / 碳水 %dg / 脂肪 %dg%n",
                w.avgCalories(), w.avgProteinG(), w.avgCarbsG(), w.avgFatG()));
        sb.append("每日餐點明細：\n");
        appendDailyMealLines(weekStart, sb);
        return sb.toString();
    }

    private void appendDailyMealLines(LocalDate weekStart, StringBuilder sb) {
        String[] dayNames = {"週一", "週二", "週三", "週四", "週五", "週六", "週日"};
        for (int i = 0; i < 7; i++) {
            LocalDate d = weekStart.plusDays(i);
            List<MealLogEntry> meals = storage.loadMeals(d);
            if (meals.isEmpty()) {
                continue;
            }
            sb.append(String.format("- %s (%s)：", dayNames[i], d));
            for (int j = 0; j < meals.size(); j++) {
                MealLogEntry m = meals.get(j);
                if (j > 0) sb.append("、");
                sb.append(String.format("%s(%dkcal, P:%dg, C:%dg, F:%dg)",
                        m.foodName(), m.calories(), m.proteinG(), m.carbsG(), m.fatG()));
            }
            sb.append('\n');
        }
    }
}
