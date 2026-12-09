package app.model;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 集中定義健身與飲食追蹤領域的不可變資料模型（Java 23 Record）。
 */
public final class NutritionModels {

    private NutritionModels() {
    }

    /**
     * 個人基本生理與運動目標設定（activityFactor = 活動係數 1.2~1.9；goal = cut / maintain / bulk）。
     */
    public record UserProfile(
            String gender,
            int age,
            double heightCm,
            double weightKg,
            double activityFactor,
            String goal) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("gender", gender);
            map.put("age", age);
            map.put("heightCm", heightCm);
            map.put("weightKg", weightKg);
            map.put("activityFactor", activityFactor);
            map.put("goal", goal);
            return map;
        }
    }

    /**
     * 依 Mifflin-St Jeor 公式計算之基礎代謝率 (BMR)、每日總消耗 (TDEE) 與營養素目標。
     */
    public record NutritionTargets(
            int bmr,
            int tdee,
            int calories,
            int proteinG,
            int carbsG,
            int fatG,
            int fiberG) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("bmr", bmr);
            map.put("tdee", tdee);
            map.put("calories", calories);
            map.put("proteinG", proteinG);
            map.put("carbsG", carbsG);
            map.put("fatG", fatG);
            map.put("fiberG", fiberG);
            return map;
        }
    }

    /**
     * 單筆飲食紀錄。
     */
    public record MealLogEntry(
            String id,
            String foodName,
            double multiplier,
            String time,
            int calories,
            int proteinG,
            int carbsG,
            int fatG,
            int fiberG) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", id);
            map.put("foodName", foodName);
            map.put("multiplier", multiplier);
            map.put("time", time);
            map.put("calories", calories);
            map.put("proteinG", proteinG);
            map.put("carbsG", carbsG);
            map.put("fatG", fatG);
            map.put("fiberG", fiberG);
            return map;
        }
    }

    /**
     * 當日累積攝取量統計。
     */
    public record IntakeTotals(int calories, int proteinG, int carbsG, int fatG, int fiberG) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("calories", calories);
            map.put("proteinG", proteinG);
            map.put("carbsG", carbsG);
            map.put("fatG", fatG);
            map.put("fiberG", fiberG);
            return map;
        }
    }

    /**
     * 提供給網頁與 Swing 桌面端共用的完整今日看板資料。
     */
    public record DailyDashboard(
            String date,
            UserProfile profile,
            NutritionTargets targets,
            IntakeTotals intake,
            List<MealLogEntry> meals,
            List<String> advice) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("date", date);
            map.put("profile", profile != null ? profile.toMap() : null);
            map.put("targets", targets != null ? targets.toMap() : null);
            map.put("intake", intake.toMap());
            map.put("meals", meals.stream().map(MealLogEntry::toMap).toList());
            map.put("advice", advice);
            return map;
        }
    }

    /**
     * 週分析中單日營養統計摘要（onTarget = 是否落於每日目標熱量合理範圍內）。
     */
    public record DailyBreakdown(
            String date,
            String dayLabel,
            int calories,
            int proteinG,
            int carbsG,
            int fatG,
            int fiberG,
            int mealCount,
            boolean onTarget) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("date", date);
            map.put("dayLabel", dayLabel);
            map.put("calories", calories);
            map.put("proteinG", proteinG);
            map.put("carbsG", carbsG);
            map.put("fatG", fatG);
            map.put("fiberG", fiberG);
            map.put("mealCount", mealCount);
            map.put("onTarget", onTarget);
            return map;
        }
    }

    /**
     * 單週飲食分析報告（availableWeeks = 所有可切換的週一日期清單，由新到舊排序）。
     */
    public record WeeklyAnalysis(
            String weekStart,
            String weekEnd,
            List<String> availableWeeks,
            int activeDays,
            int avgCalories,
            int avgProteinG,
            int avgCarbsG,
            int avgFatG,
            int avgFiberG,
            int totalCalories,
            int targetCalories,
            int adherenceDays,
            List<DailyBreakdown> days,
            List<String> weeklyAdvice) {

        public Map<String, Object> toMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("weekStart", weekStart);
            map.put("weekEnd", weekEnd);
            map.put("availableWeeks", availableWeeks);
            map.put("activeDays", activeDays);
            map.put("avgCalories", avgCalories);
            map.put("avgProteinG", avgProteinG);
            map.put("avgCarbsG", avgCarbsG);
            map.put("avgFatG", avgFatG);
            map.put("avgFiberG", avgFiberG);
            map.put("totalCalories", totalCalories);
            map.put("targetCalories", targetCalories);
            map.put("adherenceDays", adherenceDays);
            map.put("days", days.stream().map(DailyBreakdown::toMap).toList());
            map.put("weeklyAdvice", weeklyAdvice);
            return map;
        }
    }
}
