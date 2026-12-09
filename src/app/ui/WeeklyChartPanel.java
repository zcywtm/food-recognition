package app.ui;

import app.model.NutritionModels.DailyBreakdown;

import javax.swing.JPanel;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.util.List;

/**
 * 使用 Java Graphics2D 自訂繪製的週營養趨勢長條圖元件（不依賴第三方圖表套件）。
 */
public final class WeeklyChartPanel extends JPanel {

    private static final Color BG_COLOR = new Color(15, 23, 42);
    private static final Color GRID_COLOR = new Color(51, 65, 85);
    private static final Color TEXT_COLOR = new Color(226, 232, 240);
    private static final Color MUTED_COLOR = new Color(148, 163, 184);
    private static final Color ON_TARGET_COLOR = new Color(34, 197, 94);
    private static final Color OFF_TARGET_COLOR = new Color(245, 158, 11);
    private static final Color EMPTY_COLOR = new Color(51, 65, 85);
    private static final Color TARGET_LINE_COLOR = new Color(56, 189, 248);

    private static final Font LABEL_FONT = new Font("Microsoft JhengHei UI", Font.PLAIN, 12);
    private static final Font VALUE_FONT = new Font("Microsoft JhengHei UI", Font.BOLD, 12);

    private List<DailyBreakdown> days = List.of();
    private String metricKey = "calories";
    private int targetValue = 0;

    public WeeklyChartPanel() {
        setPreferredSize(new Dimension(640, 220));
        setMinimumSize(new Dimension(400, 180));
        setBackground(BG_COLOR);
    }

    public void updateData(List<DailyBreakdown> days, String metricKey, int targetValue) {
        this.days = days != null ? days : List.of();
        this.metricKey = metricKey != null ? metricKey : "calories";
        this.targetValue = Math.max(0, targetValue);
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            // 開啟反鋸齒讓圓角長條與中文標籤邊緣更平滑
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            if (days.isEmpty()) {
                drawCenteredMessage(g2, "尚無週資料可繪製");
                return;
            }
            drawBarsAndTarget(g2);
        } finally {
            g2.dispose();
        }
    }

    private void drawBarsAndTarget(Graphics2D g2) {
        int padLeft = 24, padRight = 24, padTop = 32, padBottom = 46;
        int plotW = Math.max(100, getWidth() - padLeft - padRight);
        int plotH = Math.max(60, getHeight() - padTop - padBottom);
        int baseY = padTop + plotH;

        int maxVal = computeMaxScale();
        drawBaseline(g2, padLeft, baseY, plotW);
        if (targetValue > 0) {
            drawTargetLine(g2, padLeft, plotW, baseY, plotH, maxVal);
        }

        int count = days.size();
        int slotW = plotW / count;
        int barW = Math.min(46, Math.max(18, slotW - 18));
        for (int i = 0; i < count; i++) {
            int centerX = padLeft + i * slotW + slotW / 2;
            drawSingleDayBar(g2, days.get(i), centerX, barW, baseY, plotH, maxVal);
        }
    }

    private int computeMaxScale() {
        int maxVal = Math.max(targetValue > 0 ? (int) Math.round(targetValue * 1.2) : 0, defaultMinScale());
        for (DailyBreakdown d : days) {
            maxVal = Math.max(maxVal, extractValue(d));
        }
        return Math.max(1, maxVal);
    }

    private int defaultMinScale() {
        return switch (metricKey) {
            case "proteinG" -> 100;
            case "carbsG" -> 180;
            case "fatG" -> 60;
            default -> 1500;
        };
    }

    private void drawBaseline(Graphics2D g2, int x, int y, int width) {
        g2.setColor(GRID_COLOR);
        g2.drawLine(x, y, x + width, y);
    }

    private void drawTargetLine(Graphics2D g2, int x, int width, int baseY, int plotH, int maxVal) {
        int lineY = baseY - (int) Math.round((targetValue / (double) maxVal) * plotH);
        Stroke prev = g2.getStroke();
        g2.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{6f, 4f}, 0f));
        g2.setColor(TARGET_LINE_COLOR);
        g2.drawLine(x, lineY, x + width, lineY);
        g2.setStroke(prev);

        g2.setFont(VALUE_FONT);
        String label = "目標 " + targetValue + " " + unitLabel();
        FontMetrics fm = g2.getFontMetrics();
        g2.drawString(label, x + width - fm.stringWidth(label), Math.max(14, lineY - 5));
    }

    private void drawSingleDayBar(
            Graphics2D g2, DailyBreakdown d, int centerX, int barW, int baseY, int plotH, int maxVal) {
        int val = extractValue(d);
        int barH = val > 0 ? Math.max(6, (int) Math.round((val / (double) maxVal) * plotH)) : 3;
        int x = centerX - barW / 2;
        int y = baseY - barH;

        g2.setColor(resolveBarColor(d, val));
        g2.fillRoundRect(x, y, barW, barH, 8, 8);

        g2.setFont(VALUE_FONT);
        g2.setColor(TEXT_COLOR);
        String valText = val > 0 ? String.valueOf(val) : "-";
        FontMetrics vFm = g2.getFontMetrics();
        g2.drawString(valText, centerX - vFm.stringWidth(valText) / 2, Math.max(14, y - 5));

        g2.setFont(LABEL_FONT);
        g2.setColor(TEXT_COLOR);
        FontMetrics lFm = g2.getFontMetrics();
        g2.drawString(d.dayLabel(), centerX - lFm.stringWidth(d.dayLabel()) / 2, baseY + 17);

        g2.setColor(MUTED_COLOR);
        String shortDate = d.date().length() >= 10 ? d.date().substring(5) : d.date();
        g2.drawString(shortDate, centerX - lFm.stringWidth(shortDate) / 2, baseY + 34);
    }

    private Color resolveBarColor(DailyBreakdown d, int val) {
        if (d.mealCount() == 0) {
            return EMPTY_COLOR;
        }
        if ("calories".equals(metricKey)) {
            return d.onTarget() ? ON_TARGET_COLOR : OFF_TARGET_COLOR;
        }
        boolean metricOnTarget = targetValue > 0 && val >= targetValue * 0.85 && val <= targetValue * 1.15;
        return metricOnTarget ? ON_TARGET_COLOR : OFF_TARGET_COLOR;
    }

    private int extractValue(DailyBreakdown d) {
        return switch (metricKey) {
            case "proteinG" -> d.proteinG();
            case "carbsG" -> d.carbsG();
            case "fatG" -> d.fatG();
            default -> d.calories();
        };
    }

    private String unitLabel() {
        return "calories".equals(metricKey) ? "kcal" : "g";
    }

    private void drawCenteredMessage(Graphics2D g2, String msg) {
        g2.setFont(LABEL_FONT);
        g2.setColor(MUTED_COLOR);
        FontMetrics fm = g2.getFontMetrics();
        g2.drawString(msg, (getWidth() - fm.stringWidth(msg)) / 2, getHeight() / 2);
    }
}
