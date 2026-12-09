package app.ui;

import app.config.EnvConfig;
import app.model.NutritionModels.DailyBreakdown;
import app.model.NutritionModels.DailyDashboard;
import app.model.NutritionModels.IntakeTotals;
import app.model.NutritionModels.MealLogEntry;
import app.model.NutritionModels.NutritionTargets;
import app.model.NutritionModels.UserProfile;
import app.model.NutritionModels.WeeklyAnalysis;
import app.repository.NutritionStorage;
import app.service.GeminiClient;
import app.service.NutritionService;
import app.util.ImageCompressor;
import app.util.JsonHelper;

import javax.imageio.ImageIO;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * 純 Java Swing 桌面應用程式，與 Web API 共用同一套 NutritionService 與本地檔案儲存層。
 */
public final class FitnessDesktopApp extends JFrame {

    private static final Font UI_FONT = new Font("Microsoft JhengHei UI", Font.PLAIN, 15);
    private static final Font TITLE_FONT = new Font("Microsoft JhengHei UI", Font.BOLD, 17);

    private final GeminiClient geminiClient;
    private final NutritionService nutritionService;

    private record SelectOption<T>(T value, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    private final JComboBox<SelectOption<String>> genderBox = new JComboBox<>(new SelectOption[]{
            new SelectOption<>("male", "男"),
            new SelectOption<>("female", "女")
    });
    private final JTextField ageField = new JTextField("25", 4);
    private final JTextField heightField = new JTextField("172", 5);
    private final JTextField weightField = new JTextField("68", 5);
    private final JComboBox<SelectOption<Double>> activityBox = new JComboBox<>(new SelectOption[]{
            new SelectOption<>(1.2, "幾乎不運動（久坐少走動）"),
            new SelectOption<>(1.375, "每週運動 1～2 次"),
            new SelectOption<>(1.55, "每週運動 3～5 次"),
            new SelectOption<>(1.725, "每週運動 6～7 次"),
            new SelectOption<>(1.9, "每日高強度訓練／體力勞動")
    });
    private final JComboBox<SelectOption<String>> goalBox = new JComboBox<>(new SelectOption[]{
            new SelectOption<>("cut", "減脂 (-400 kcal)"),
            new SelectOption<>("maintain", "維持體重"),
            new SelectOption<>("bulk", "增肌 (+300 kcal)")
    });

    private final JLabel tdeeSummaryLabel = new JLabel("尚未設定個人目標");
    private final JProgressBar calBar = new JProgressBar();
    private final JProgressBar protBar = new JProgressBar();
    private final JProgressBar carbsBar = new JProgressBar();
    private final JProgressBar fatBar = new JProgressBar();
    private final JProgressBar fiberBar = new JProgressBar();
    private final JTextArea adviceArea = new JTextArea(4, 32);

    private final JComboBox<SelectOption<String>> modeBox = new JComboBox<>(new SelectOption[]{
            new SelectOption<>("meal", "一般餐點估算"),
            new SelectOption<>("nutrition_label", "營養標示表讀取 (OCR)")
    });
    private final JLabel previewLabel = new JLabel("尚未選擇圖片", SwingConstants.CENTER);
    private final JTextField noteField = new JTextField();
    private final JButton analyzeBtn = new JButton("開始估算熱量");
    private final JLabel statusLabel = new JLabel("就緒");

    private final JLabel resultTitleLabel = new JLabel("等待辨識食物照片");
    private final JTextArea resultDetailArea = new JTextArea(8, 36);
    private final JComboBox<String> multiplierBox = new JComboBox<>(new String[]{"0.5", "1.0", "1.5", "2.0"});
    private final JButton addMealBtn = new JButton("加入今日紀錄");
    private final JButton openResultWinBtn = new JButton("在新視窗檢視");

    private final DefaultTableModel mealTableModel = new DefaultTableModel(
            new Object[]{"ID", "時間", "餐點名稱", "倍率", "熱量(kcal)", "蛋白(g)", "碳水(g)", "脂肪(g)"}, 0) {
        @Override
        public boolean isCellEditable(int row, int col) {
            return false;
        }
    };
    private final JTable mealTable = new JTable(mealTableModel);

    private final JComboBox<String> weekCombo = new JComboBox<>();
    private final JComboBox<SelectOption<String>> weeklyMetricBox = new JComboBox<>(new SelectOption[]{
            new SelectOption<>("calories", "總熱量 (kcal)"),
            new SelectOption<>("proteinG", "蛋白質 (g)"),
            new SelectOption<>("carbsG", "碳水化合物 (g)"),
            new SelectOption<>("fatG", "脂肪 (g)")
    });
    private final JLabel weeklyKpiLabel = new JLabel("尚無週分析資料");
    private final WeeklyChartPanel weeklyChartPanel = new WeeklyChartPanel();
    private final DefaultTableModel weeklyTableModel = new DefaultTableModel(
            new Object[]{"星期", "日期", "餐數", "熱量(kcal)", "蛋白(g)", "碳水(g)", "脂肪(g)", "達標"}, 0) {
        @Override
        public boolean isCellEditable(int row, int col) {
            return false;
        }
    };
    private final JTable weeklyTable = new JTable(weeklyTableModel);
    private final JTextArea weeklyAdviceArea = new JTextArea(5, 36);
    private final JButton aiWeeklyBtn = new JButton("AI 產生本週飲食健檢");
    private boolean updatingWeekCombo = false;
    private WeeklyAnalysis lastWeeklyAnalysis;
    private NutritionTargets lastTargets;

    private File selectedFile;
    private Map<String, Object> lastRecognizedMap;

    public static void main(String[] args) {
        EnvConfig config = EnvConfig.load();
        GeminiClient gemini = new GeminiClient(config);
        NutritionService nutrition = new NutritionService(new NutritionStorage());
        SwingUtilities.invokeLater(() -> launch(gemini, nutrition));
    }

    public static void launch(GeminiClient geminiClient, NutritionService nutritionService) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
        }
        FitnessDesktopApp frame = new FitnessDesktopApp(geminiClient, nutritionService);
        frame.setVisible(true);
    }

    private FitnessDesktopApp(GeminiClient geminiClient, NutritionService nutritionService) {
        super("Fitness AI - 食物熱量辨識與營養追蹤 (Java Swing)");
        this.geminiClient = geminiClient;
        this.nutritionService = nutritionService;

        setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        setSize(1220, 820);
        setLocationRelativeTo(null);
        setLayout(new BorderLayout(12, 12));

        add(buildTopDashboardPanel(), BorderLayout.NORTH);
        add(buildMainSplitPane(), BorderLayout.CENTER);

        refreshDashboard();
    }

    private JPanel buildTopDashboardPanel() {
        JPanel container = new JPanel(new BorderLayout(10, 10));
        container.setBorder(BorderFactory.createTitledBorder("今日營養目標與飲食建議（與網頁共用 java/data/ 紀錄）"));
        container.add(buildProfileBar(), BorderLayout.NORTH);
        container.add(buildTrackerSplitPanel(), BorderLayout.CENTER);
        return container;
    }

    private JPanel buildProfileBar() {
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        activityBox.setSelectedIndex(2);
        multiplierBox.setSelectedItem("1.0");

        JButton saveProfileBtn = new JButton("計算 TDEE 並儲存");
        saveProfileBtn.addActionListener(e -> saveProfileFromForm());

        bar.add(new JLabel("性別:"));
        bar.add(genderBox);
        bar.add(new JLabel("年齡:"));
        bar.add(ageField);
        bar.add(new JLabel("身高(cm):"));
        bar.add(heightField);
        bar.add(new JLabel("體重(kg):"));
        bar.add(weightField);
        bar.add(new JLabel("每週運動:"));
        bar.add(activityBox);
        bar.add(new JLabel("目標:"));
        bar.add(goalBox);
        bar.add(saveProfileBtn);
        tdeeSummaryLabel.setFont(TITLE_FONT);
        bar.add(tdeeSummaryLabel);
        return bar;
    }

    private JPanel buildTrackerSplitPanel() {
        JPanel panel = new JPanel(new GridLayout(1, 2, 16, 8));
        JPanel barsPanel = new JPanel(new GridLayout(5, 1, 6, 6));
        for (JProgressBar bar : List.of(calBar, protBar, carbsBar, fatBar, fiberBar)) {
            bar.setStringPainted(true);
            bar.setFont(UI_FONT);
            barsPanel.add(bar);
        }

        adviceArea.setEditable(false);
        adviceArea.setLineWrap(true);
        adviceArea.setWrapStyleWord(true);
        adviceArea.setFont(UI_FONT);
        JScrollPane adviceScroll = new JScrollPane(adviceArea);
        adviceScroll.setBorder(BorderFactory.createTitledBorder("個人化飲食建議"));

        panel.add(barsPanel);
        panel.add(adviceScroll);
        return panel;
    }

    private JSplitPane buildMainSplitPane() {
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, buildLeftUploadPanel(), buildRightResultPanel());
        split.setDividerLocation(420);
        split.setResizeWeight(0.35);
        return split;
    }

    private JPanel buildLeftUploadPanel() {
        JPanel left = new JPanel();
        left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));
        left.setBorder(BorderFactory.createEmptyBorder(8, 12, 12, 8));

        JPanel modeRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 2));
        modeBox.setFont(UI_FONT);
        modeRow.add(new JLabel("辨識模式:"));
        modeRow.add(modeBox);

        JPanel imgBtnRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        JButton chooseBtn = new JButton("選擇食物照片...");
        chooseBtn.setFont(TITLE_FONT);
        chooseBtn.addActionListener(e -> chooseImageFile());
        JButton clearImgBtn = new JButton("清除圖片");
        clearImgBtn.addActionListener(e -> clearSelectedImage());
        imgBtnRow.add(chooseBtn);
        imgBtnRow.add(clearImgBtn);

        previewLabel.setPreferredSize(new Dimension(360, 190));
        previewLabel.setMaximumSize(new Dimension(420, 205));
        previewLabel.setBorder(BorderFactory.createLineBorder(Color.GRAY));

        JPanel chipsPanel = buildQuickNoteChipsPanel();
        analyzeBtn.setEnabled(false);
        analyzeBtn.setFont(TITLE_FONT);
        analyzeBtn.addActionListener(e -> runRecognitionInBackground());

        noteField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { updateAnalyzeButtonState(); }
            @Override public void removeUpdate(DocumentEvent e) { updateAnalyzeButtonState(); }
            @Override public void changedUpdate(DocumentEvent e) { updateAnalyzeButtonState(); }
        });

        left.add(modeRow);
        left.add(Box.createVerticalStrut(4));
        left.add(imgBtnRow);
        left.add(Box.createVerticalStrut(8));
        left.add(previewLabel);
        left.add(Box.createVerticalStrut(10));
        left.add(new JLabel("餐點描述 / 補充說明（忘記拍照可直接寫在這裡）："));
        noteField.setMaximumSize(new Dimension(Integer.MAX_VALUE, 36));
        noteField.setFont(UI_FONT);
        left.add(noteField);
        left.add(chipsPanel);
        left.add(Box.createVerticalStrut(10));
        left.add(analyzeBtn);
        left.add(Box.createVerticalStrut(6));
        left.add(statusLabel);
        return left;
    }

    private JPanel buildQuickNoteChipsPanel() {
        JPanel chips = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 6));
        for (String hint : List.of("飯只吃一半", "去皮不吃", "少油少鹽", "兩人分食", "飲料無糖")) {
            JButton btn = new JButton("+ " + hint);
            btn.addActionListener(e -> appendNoteText(hint));
            chips.add(btn);
        }
        return chips;
    }

    private JPanel buildRightResultPanel() {
        JPanel right = new JPanel(new BorderLayout(10, 10));
        right.setBorder(BorderFactory.createEmptyBorder(8, 8, 12, 12));

        JPanel topResultBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 4));
        resultTitleLabel.setFont(TITLE_FONT);
        addMealBtn.setEnabled(false);
        addMealBtn.addActionListener(e -> addLastRecognizedMeal());
        openResultWinBtn.setEnabled(false);
        openResultWinBtn.addActionListener(e -> openRecognitionWindow(resultTitleLabel.getText(), resultDetailArea.getText()));
        topResultBar.add(resultTitleLabel);
        topResultBar.add(new JLabel("份量倍率:"));
        topResultBar.add(multiplierBox);
        topResultBar.add(addMealBtn);
        topResultBar.add(openResultWinBtn);

        resultDetailArea.setEditable(false);
        resultDetailArea.setLineWrap(true);
        resultDetailArea.setWrapStyleWord(true);
        resultDetailArea.setFont(UI_FONT);
        resultDetailArea.setRows(4);

        JPanel topCard = new JPanel(new BorderLayout(6, 6));
        topCard.add(topResultBar, BorderLayout.NORTH);
        topCard.add(new JScrollPane(resultDetailArea), BorderLayout.CENTER);

        right.add(topCard, BorderLayout.NORTH);
        right.add(buildDailyLogPanel(), BorderLayout.CENTER);

        JTabbedPane tabs = new JTabbedPane();
        tabs.setFont(UI_FONT);
        tabs.addTab("餐點辨識與今日紀錄", right);
        tabs.addTab("週分析統計", buildWeeklyPanel());

        JPanel wrapper = new JPanel(new BorderLayout());
        wrapper.add(tabs, BorderLayout.CENTER);
        return wrapper;
    }

    private JPanel buildWeeklyPanel() {
        JPanel panel = new JPanel(new BorderLayout(10, 10));
        panel.setBorder(BorderFactory.createEmptyBorder(8, 8, 12, 12));

        JPanel topBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 4));
        weekCombo.setFont(UI_FONT);
        weekCombo.addActionListener(e -> {
            if (!updatingWeekCombo && weekCombo.getSelectedItem() != null) {
                refreshWeeklyAnalysis(LocalDate.parse(String.valueOf(weekCombo.getSelectedItem())));
            }
        });
        JButton seedBtn = new JButton("載入範例假資料");
        seedBtn.addActionListener(e -> {
            int seeded = nutritionService.seedDemoData();
            refreshDashboard();
            JOptionPane.showMessageDialog(this, "已補齊 " + seeded + " 天範例假資料，可使用週次選單切換檢視！");
        });
        JButton exportCsvBtn = new JButton("匯出週報 CSV");
        exportCsvBtn.addActionListener(e -> exportSelectedWeekCsv());
        weeklyKpiLabel.setFont(TITLE_FONT);

        weeklyMetricBox.setFont(UI_FONT);
        weeklyMetricBox.addActionListener(e -> redrawWeeklyChart());
        aiWeeklyBtn.addActionListener(e -> runWeeklyAiReviewInBackground());

        topBar.add(new JLabel("選擇週次(週一):"));
        topBar.add(weekCombo);
        topBar.add(new JLabel("圖表指標:"));
        topBar.add(weeklyMetricBox);
        topBar.add(exportCsvBtn);
        topBar.add(seedBtn);
        topBar.add(aiWeeklyBtn);

        JPanel headerWrap = new JPanel(new BorderLayout(4, 4));
        headerWrap.add(topBar, BorderLayout.NORTH);
        headerWrap.add(weeklyKpiLabel, BorderLayout.SOUTH);

        weeklyTable.setRowHeight(24);
        weeklyTable.setFont(UI_FONT);
        JSplitPane chartAndTableSplit = new JSplitPane(
                JSplitPane.VERTICAL_SPLIT, weeklyChartPanel, new JScrollPane(weeklyTable));
        chartAndTableSplit.setDividerLocation(215);
        chartAndTableSplit.setResizeWeight(0.52);

        weeklyAdviceArea.setEditable(false);
        weeklyAdviceArea.setLineWrap(true);
        weeklyAdviceArea.setWrapStyleWord(true);
        weeklyAdviceArea.setFont(UI_FONT);
        JScrollPane adviceScroll = new JScrollPane(weeklyAdviceArea);
        adviceScroll.setBorder(BorderFactory.createTitledBorder("本週分析與下週調整建議"));

        panel.add(headerWrap, BorderLayout.NORTH);
        panel.add(chartAndTableSplit, BorderLayout.CENTER);
        panel.add(adviceScroll, BorderLayout.SOUTH);
        return panel;
    }

    private JPanel buildDailyLogPanel() {
        JPanel logPanel = new JPanel(new BorderLayout(6, 6));
        logPanel.setBorder(BorderFactory.createTitledBorder("今日飲食紀錄"));
        mealTable.setRowHeight(26);
        mealTable.setFont(UI_FONT);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton addManualBtn = new JButton("手動新增餐點");
        JButton editBtn = new JButton("編輯選取紀錄");
        JButton deleteBtn = new JButton("刪除選取紀錄");
        JButton clearBtn = new JButton("清空今日紀錄");
        addManualBtn.addActionListener(e -> showMealEditorDialog(null));
        editBtn.addActionListener(e -> editSelectedMeal());
        deleteBtn.addActionListener(e -> deleteSelectedMeal());
        clearBtn.addActionListener(e -> {
            nutritionService.clearTodayMeals();
            refreshDashboard();
        });
        actions.add(addManualBtn);
        actions.add(editBtn);
        actions.add(deleteBtn);
        actions.add(clearBtn);

        logPanel.add(new JScrollPane(mealTable), BorderLayout.CENTER);
        logPanel.add(actions, BorderLayout.SOUTH);
        return logPanel;
    }

    private void chooseImageFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("圖片檔案 (JPG, PNG, WebP, GIF)", "jpg", "jpeg", "png", "webp", "gif"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        selectedFile = chooser.getSelectedFile();
        updateAnalyzeButtonState();
        statusLabel.setText("已選擇：" + selectedFile.getName());
        renderPreviewThumbnail(selectedFile);
    }

    private void clearSelectedImage() {
        selectedFile = null;
        previewLabel.setIcon(null);
        previewLabel.setText("尚未選擇圖片（可直接輸入文字讓 AI 估算）");
        updateAnalyzeButtonState();
    }

    private void updateAnalyzeButtonState() {
        boolean hasInput = selectedFile != null || !noteField.getText().trim().isEmpty();
        analyzeBtn.setEnabled(hasInput);
    }

    private void renderPreviewThumbnail(File file) {
        try {
            BufferedImage img = ImageIO.read(file);
            if (img == null) {
                previewLabel.setIcon(null);
                previewLabel.setText("<html>已選擇：" + file.getName() + "<br>(Swing 原生預覽不支援此格式，仍可送出辨識)</html>");
                return;
            }
            Image scaled = img.getScaledInstance(320, 210, Image.SCALE_SMOOTH);
            previewLabel.setText(null);
            previewLabel.setIcon(new ImageIcon(scaled));
        } catch (Exception e) {
            previewLabel.setIcon(null);
            previewLabel.setText("預覽讀取失敗：" + e.getMessage());
        }
    }

    private void appendNoteText(String phrase) {
        String current = noteField.getText().trim();
        if (current.isEmpty()) {
            noteField.setText(phrase);
        } else if (!current.contains(phrase)) {
            noteField.setText(current + "、" + phrase);
        }
    }

    @SuppressWarnings("unchecked")
    private void runRecognitionInBackground() {
        String noteText = noteField.getText().trim();
        if (selectedFile == null && noteText.isEmpty()) {
            return;
        }
        SelectOption<String> modeOpt = (SelectOption<String>) modeBox.getSelectedItem();
        String mode = modeOpt != null ? modeOpt.value() : "meal";
        analyzeBtn.setEnabled(false);
        addMealBtn.setEnabled(false);
        statusLabel.setText(selectedFile != null ? "正在壓縮圖片並呼叫 Gemini API..." : "正在依文字描述呼叫 Gemini API...");

        // 使用 SwingWorker 於背景執行緒進行網路 I/O，避免凍結 Swing 畫面事件執行緒 (EDT)
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() throws Exception {
                if (selectedFile == null) {
                    return geminiClient.analyzeText(noteText, mode);
                }
                byte[] rawBytes = Files.readAllBytes(selectedFile.toPath());
                String mimeType = detectMimeType(selectedFile.getName());
                ImageCompressor.CompressedImage prepared = ImageCompressor.compressIfNeeded(rawBytes, mimeType);
                return geminiClient.analyzeImage(prepared.bytes(), prepared.mimeType(), noteText, mode);
            }

            @Override
            protected void done() {
                updateAnalyzeButtonState();
                try {
                    String json = get();
                    displayRecognitionResult(json);
                    statusLabel.setText("辨識完成");
                } catch (Exception ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    statusLabel.setText("辨識失敗");
                    JOptionPane.showMessageDialog(FitnessDesktopApp.this,
                            "辨識失敗：" + cause.getMessage(), "錯誤", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private void displayRecognitionResult(String json) {
        Map<String, Object> parsed = JsonHelper.asMap(JsonHelper.parse(json));
        if (parsed == null) {
            resultTitleLabel.setText("解析結果");
            resultDetailArea.setText(json);
            return;
        }
        lastRecognizedMap = parsed;
        String name = JsonHelper.asString(parsed.get("food_name"), "餐點辨識結果");
        int kcal = JsonHelper.asInt(parsed.get("calories_kcal"), 0);
        resultTitleLabel.setText(String.format("%s — %d kcal", name, kcal));
        addMealBtn.setEnabled(true);

        Map<String, Object> macros = JsonHelper.asMap(parsed.get("macros"));
        StringBuilder sb = new StringBuilder();
        if (macros != null) {
            sb.append(String.format("三大營養素：蛋白質 %dg | 碳水 %dg | 脂肪 %dg | 纖維 %dg%n%n",
                    JsonHelper.asInt(macros.get("protein_g"), 0),
                    JsonHelper.asInt(macros.get("carbs_g"), 0),
                    JsonHelper.asInt(macros.get("fat_g"), 0),
                    JsonHelper.asInt(macros.get("fiber_g"), 0)));
        }
        appendItemsDetail(parsed, sb);
        sb.append("摘要：").append(JsonHelper.asString(parsed.get("summary"), "")).append("\n\n");
        String assumption = JsonHelper.asString(parsed.get("portion_assumption"), "");
        if (!assumption.isBlank()) {
            sb.append("估算基準：").append(assumption).append("\n\n");
        }
        String tip = JsonHelper.asString(parsed.get("health_tips"), "");
        if (!tip.isBlank()) {
            sb.append("飲食建議：").append(tip).append("\n");
        }
        String detailText = sb.toString();
        resultDetailArea.setText(detailText);
        openResultWinBtn.setEnabled(true);
        openRecognitionWindow(resultTitleLabel.getText(), detailText);
    }

    private void appendItemsDetail(Map<String, Object> parsed, StringBuilder sb) {
        List<Object> items = JsonHelper.asList(parsed.get("items"));
        if (items == null || items.isEmpty()) {
            return;
        }
        sb.append("單項食材拆解：\n");
        for (Object obj : items) {
            Map<String, Object> item = JsonHelper.asMap(obj);
            if (item != null) {
                sb.append(String.format("• %s（%s）：%d kcal%n",
                        JsonHelper.asString(item.get("name"), "食材"),
                        JsonHelper.asString(item.get("portion"), "1份"),
                        JsonHelper.asInt(item.get("calories_kcal"), 0)));
            }
        }
        sb.append("\n");
    }

    // 開啟獨立分析視窗顯示食物辨識詳情，方便比對主畫面紀錄並直接操作加入今日紀錄
    private void openRecognitionWindow(String headerText, String detailText) {
        JDialog dialog = new JDialog(this, "食物分析結果詳情", false);
        dialog.setSize(640, 520);
        dialog.setLocationRelativeTo(this);
        dialog.setLayout(new BorderLayout(10, 10));

        JLabel title = new JLabel(headerText);
        title.setFont(new Font("Microsoft JhengHei UI", Font.BOLD, 20));
        title.setBorder(BorderFactory.createEmptyBorder(12, 14, 4, 14));

        JTextArea area = new JTextArea(detailText);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(new Font("Microsoft JhengHei UI", Font.PLAIN, 16));
        area.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));

        JComboBox<String> winMultBox = new JComboBox<>(new String[]{"0.5", "1.0", "1.5", "2.0"});
        winMultBox.setSelectedItem(multiplierBox.getSelectedItem());
        JButton winAddBtn = new JButton("加入今日紀錄");
        winAddBtn.setFont(TITLE_FONT);
        winAddBtn.addActionListener(e -> {
            multiplierBox.setSelectedItem(winMultBox.getSelectedItem());
            addLastRecognizedMeal();
            dialog.dispose();
        });
        JButton closeBtn = new JButton("關閉");
        closeBtn.addActionListener(e -> dialog.dispose());

        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 8));
        footer.add(new JLabel("份量倍率:"));
        footer.add(winMultBox);
        footer.add(winAddBtn);
        footer.add(closeBtn);

        dialog.add(title, BorderLayout.NORTH);
        dialog.add(new JScrollPane(area), BorderLayout.CENTER);
        dialog.add(footer, BorderLayout.SOUTH);
        dialog.setVisible(true);
    }

    private void addLastRecognizedMeal() {
        if (lastRecognizedMap == null) {
            return;
        }
        double mult = Double.parseDouble(String.valueOf(multiplierBox.getSelectedItem()));
        Map<String, Object> macros = JsonHelper.asMap(lastRecognizedMap.get("macros"));
        nutritionService.addMeal(
                JsonHelper.asString(lastRecognizedMap.get("food_name"), "未命名餐點"),
                mult,
                JsonHelper.asInt(lastRecognizedMap.get("calories_kcal"), 0),
                macros != null ? JsonHelper.asInt(macros.get("protein_g"), 0) : 0,
                macros != null ? JsonHelper.asInt(macros.get("carbs_g"), 0) : 0,
                macros != null ? JsonHelper.asInt(macros.get("fat_g"), 0) : 0,
                macros != null ? JsonHelper.asInt(macros.get("fiber_g"), 0) : 0
        );
        refreshDashboard();
        statusLabel.setText("已加入今日飲食紀錄");
    }

    @SuppressWarnings("unchecked")
    private void saveProfileFromForm() {
        try {
            SelectOption<String> genderOpt = (SelectOption<String>) genderBox.getSelectedItem();
            SelectOption<Double> activityOpt = (SelectOption<Double>) activityBox.getSelectedItem();
            SelectOption<String> goalOpt = (SelectOption<String>) goalBox.getSelectedItem();
            UserProfile profile = new UserProfile(
                    genderOpt != null ? genderOpt.value() : "male",
                    Integer.parseInt(ageField.getText().trim()),
                    Double.parseDouble(heightField.getText().trim()),
                    Double.parseDouble(weightField.getText().trim()),
                    activityOpt != null ? activityOpt.value() : 1.55,
                    goalOpt != null ? goalOpt.value() : "maintain"
            );
            nutritionService.saveProfile(profile);
            refreshDashboard();
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "個人資料格式錯誤：" + ex.getMessage(), "錯誤", JOptionPane.WARNING_MESSAGE);
        }
    }

    private void deleteSelectedMeal() {
        int row = mealTable.getSelectedRow();
        if (row < 0) {
            return;
        }
        String id = String.valueOf(mealTableModel.getValueAt(row, 0));
        nutritionService.deleteMeal(id);
        refreshDashboard();
    }

    private void editSelectedMeal() {
        int row = mealTable.getSelectedRow();
        if (row < 0) {
            JOptionPane.showMessageDialog(this, "請先在表格點選要編輯的餐點紀錄。", "提示", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        String id = String.valueOf(mealTableModel.getValueAt(row, 0));
        nutritionService.getTodayDashboard().meals().stream()
                .filter(m -> m.id().equals(id))
                .findFirst()
                .ifPresent(this::showMealEditorDialog);
    }

    private void showMealEditorDialog(MealLogEntry existing) {
        JTextField nameField = new JTextField(existing != null ? existing.foodName() : "", 16);
        JTextField calField = new JTextField(existing != null ? String.valueOf(existing.calories()) : "0", 6);
        JTextField protField = new JTextField(existing != null ? String.valueOf(existing.proteinG()) : "0", 6);
        JTextField carbsField = new JTextField(existing != null ? String.valueOf(existing.carbsG()) : "0", 6);
        JTextField fatField = new JTextField(existing != null ? String.valueOf(existing.fatG()) : "0", 6);
        JTextField fiberField = new JTextField(existing != null ? String.valueOf(existing.fiberG()) : "0", 6);
        JTextField multField = new JTextField(existing != null ? String.valueOf(existing.multiplier()) : "1.0", 5);

        JPanel form = new JPanel(new GridLayout(0, 2, 8, 6));
        form.add(new JLabel("餐點名稱:")); form.add(nameField);
        form.add(new JLabel("熱量 (kcal):")); form.add(calField);
        form.add(new JLabel("蛋白質 (g):")); form.add(protField);
        form.add(new JLabel("碳水 (g):")); form.add(carbsField);
        form.add(new JLabel("脂肪 (g):")); form.add(fatField);
        form.add(new JLabel("膳食纖維 (g):")); form.add(fiberField);
        form.add(new JLabel("倍率:")); form.add(multField);

        String title = existing == null ? "手動新增餐點" : "編輯餐點紀錄";
        if (JOptionPane.showConfirmDialog(this, form, title, JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
            return;
        }
        try {
            saveDialogMeal(existing, nameField, calField, protField, carbsField, fatField, fiberField, multField);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "儲存失敗：" + ex.getMessage(), "錯誤", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void saveDialogMeal(
            MealLogEntry existing, JTextField nameField, JTextField calField, JTextField protField,
            JTextField carbsField, JTextField fatField, JTextField fiberField, JTextField multField) {
        String name = nameField.getText().trim();
        int cal = Integer.parseInt(calField.getText().trim());
        int prot = Integer.parseInt(protField.getText().trim());
        int carbs = Integer.parseInt(carbsField.getText().trim());
        int fat = Integer.parseInt(fatField.getText().trim());
        int fiber = Integer.parseInt(fiberField.getText().trim());
        double mult = Double.parseDouble(multField.getText().trim());

        if (existing == null) {
            nutritionService.addMeal(name, mult, cal, prot, carbs, fat, fiber);
        } else {
            nutritionService.updateMeal(existing.id(), name, mult, cal, prot, carbs, fat, fiber);
        }
        refreshDashboard();
    }

    private void exportSelectedWeekCsv() {
        LocalDate weekDate = weekCombo.getSelectedItem() != null
                ? LocalDate.parse(String.valueOf(weekCombo.getSelectedItem()))
                : LocalDate.now();
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new File("weekly-report-" + weekDate + ".csv"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        try {
            String csv = nutritionService.exportWeeklyCsv(weekDate);
            Files.writeString(chooser.getSelectedFile().toPath(), csv, StandardCharsets.UTF_8);
            JOptionPane.showMessageDialog(this, "已匯出 CSV 報表：" + chooser.getSelectedFile().getName());
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "匯出失敗：" + ex.getMessage(), "錯誤", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void refreshDashboard() {
        DailyDashboard dash = nutritionService.getTodayDashboard();
        syncTableRows(dash.meals());
        if (dash.profile() == null || dash.targets() == null) {
            tdeeSummaryLabel.setText("尚未設定個人目標");
            adviceArea.setText("請先於上方輸入個人資料並點擊「計算 TDEE 並儲存」。");
            return;
        }
        syncProfileControls(dash.profile());
        NutritionTargets t = dash.targets();
        lastTargets = t;
        IntakeTotals in = dash.intake();
        tdeeSummaryLabel.setText(String.format("BMR: %d | TDEE: %d | 目標: %d kcal", t.bmr(), t.tdee(), t.calories()));

        updateBar(calBar, "熱量", in.calories(), t.calories(), "kcal");
        updateBar(protBar, "蛋白質", in.proteinG(), t.proteinG(), "g");
        updateBar(carbsBar, "碳水", in.carbsG(), t.carbsG(), "g");
        updateBar(fatBar, "脂肪", in.fatG(), t.fatG(), "g");
        updateBar(fiberBar, "纖維", in.fiberG(), t.fiberG(), "g");
        adviceArea.setText(String.join("\n", prependBullet(dash.advice())));
        LocalDate selectedWeek = weekCombo.getSelectedItem() != null
                ? LocalDate.parse(String.valueOf(weekCombo.getSelectedItem()))
                : LocalDate.now();
        refreshWeeklyAnalysis(selectedWeek);
    }

    private void refreshWeeklyAnalysis(LocalDate dateInWeek) {
        WeeklyAnalysis w = nutritionService.getWeeklyAnalysis(dateInWeek);
        lastWeeklyAnalysis = w;
        updatingWeekCombo = true;
        try {
            weekCombo.removeAllItems();
            for (String week : w.availableWeeks()) {
                weekCombo.addItem(week);
            }
            weekCombo.setSelectedItem(w.weekStart());
        } finally {
            updatingWeekCombo = false;
        }

        weeklyKpiLabel.setText(String.format("%s ~ %s | 依 %d 天平均：熱量 %d (目標 %d) | 蛋白 %dg · 碳水 %dg · 脂肪 %dg | 達標 %d 天",
                w.weekStart(), w.weekEnd(), w.activeDays(), w.avgCalories(), w.targetCalories(),
                w.avgProteinG(), w.avgCarbsG(), w.avgFatG(), w.adherenceDays()));

        weeklyTableModel.setRowCount(0);
        for (DailyBreakdown d : w.days()) {
            String status = d.mealCount() == 0 ? "-" : (d.onTarget() ? "達標" : "偏離");
            weeklyTableModel.addRow(new Object[]{
                    d.dayLabel(), d.date(), d.mealCount(), d.calories(), d.proteinG(), d.carbsG(), d.fatG(), status
            });
        }
        weeklyAdviceArea.setText(String.join("\n", prependBullet(w.weeklyAdvice())));
        redrawWeeklyChart();
    }

    @SuppressWarnings("unchecked")
    private void redrawWeeklyChart() {
        if (lastWeeklyAnalysis == null) {
            return;
        }
        SelectOption<String> metricOpt = (SelectOption<String>) weeklyMetricBox.getSelectedItem();
        String metric = metricOpt != null ? metricOpt.value() : "calories";
        int targetVal = switch (metric) {
            case "proteinG" -> lastTargets != null ? lastTargets.proteinG() : 0;
            case "carbsG" -> lastTargets != null ? lastTargets.carbsG() : 0;
            case "fatG" -> lastTargets != null ? lastTargets.fatG() : 0;
            default -> lastWeeklyAnalysis.targetCalories();
        };
        weeklyChartPanel.updateData(lastWeeklyAnalysis.days(), metric, targetVal);
    }

    private void runWeeklyAiReviewInBackground() {
        LocalDate weekDate = weekCombo.getSelectedItem() != null
                ? LocalDate.parse(String.valueOf(weekCombo.getSelectedItem()))
                : LocalDate.now();
        aiWeeklyBtn.setEnabled(false);
        aiWeeklyBtn.setText("AI 分析中...");

        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() {
                return nutritionService.generateWeeklyAiReview(weekDate, geminiClient);
            }

            @Override
            protected void done() {
                aiWeeklyBtn.setEnabled(true);
                aiWeeklyBtn.setText("AI 產生本週飲食健檢");
                try {
                    String json = get();
                    String formatted = formatWeeklyAiReviewText(json);
                    openTextAnalysisWindow("AI 週報飲食健檢 (" + weekDate + " 週)", formatted);
                } catch (Exception ex) {
                    Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
                    JOptionPane.showMessageDialog(FitnessDesktopApp.this,
                            "AI 週健檢失敗：" + cause.getMessage(), "錯誤", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private void openTextAnalysisWindow(String windowTitle, String content) {
        JDialog dialog = new JDialog(this, windowTitle, false);
        dialog.setSize(660, 520);
        dialog.setLocationRelativeTo(this);
        dialog.setLayout(new BorderLayout(10, 10));

        JLabel title = new JLabel(windowTitle);
        title.setFont(new Font("Microsoft JhengHei UI", Font.BOLD, 19));
        title.setBorder(BorderFactory.createEmptyBorder(12, 14, 4, 14));

        JTextArea area = new JTextArea(content);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(new Font("Microsoft JhengHei UI", Font.PLAIN, 16));
        area.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));

        JButton closeBtn = new JButton("關閉");
        closeBtn.addActionListener(e -> dialog.dispose());
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 8));
        footer.add(closeBtn);

        dialog.add(title, BorderLayout.NORTH);
        dialog.add(new JScrollPane(area), BorderLayout.CENTER);
        dialog.add(footer, BorderLayout.SOUTH);
        dialog.setVisible(true);
    }

    private String formatWeeklyAiReviewText(String json) {
        Map<String, Object> rev = JsonHelper.asMap(JsonHelper.parse(json));
        if (rev == null) {
            return json;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("【AI 週健檢評分】").append(JsonHelper.asString(rev.get("overall_score"), "-")).append("\n");
        appendReviewSection(sb, "做得好的地方", JsonHelper.asList(rev.get("highlights")));
        appendReviewSection(sb, "待調整問題", JsonHelper.asList(rev.get("issues")));
        appendReviewSection(sb, "具體換餐建議", JsonHelper.asList(rev.get("meal_swaps")));
        String plan = JsonHelper.asString(rev.get("next_week_plan"), "");
        if (!plan.isBlank()) {
            sb.append("【下週執行重點】").append(plan);
        }
        return sb.toString();
    }

    private void appendReviewSection(StringBuilder sb, String title, List<Object> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        sb.append("【").append(title).append("】\n");
        for (Object item : items) {
            sb.append("• ").append(item).append("\n");
        }
    }

    private List<String> prependBullet(List<String> lines) {
        return lines.stream().map(s -> "• " + s).toList();
    }

    private void updateBar(JProgressBar bar, String name, int current, int target, String unit) {
        bar.setMaximum(Math.max(1, target));
        bar.setValue(Math.min(current, target));
        bar.setString(String.format("%s：%d / %d %s", name, current, target, unit));
    }

    private void syncProfileControls(UserProfile p) {
        selectByValue(genderBox, p.gender());
        ageField.setText(String.valueOf(p.age()));
        heightField.setText(String.valueOf(p.heightCm()));
        weightField.setText(String.valueOf(p.weightKg()));
        selectByValue(activityBox, p.activityFactor());
        selectByValue(goalBox, p.goal());
    }

    private <T> void selectByValue(JComboBox<SelectOption<T>> box, T targetValue) {
        for (int i = 0; i < box.getItemCount(); i++) {
            SelectOption<T> opt = box.getItemAt(i);
            if (opt.value().equals(targetValue)) {
                box.setSelectedIndex(i);
                return;
            }
        }
    }

    private void syncTableRows(List<MealLogEntry> meals) {
        mealTableModel.setRowCount(0);
        for (MealLogEntry m : meals) {
            mealTableModel.addRow(new Object[]{
                    m.id(), m.time(), m.foodName(), m.multiplier() + "x",
                    m.calories(), m.proteinG(), m.carbsG(), m.fatG()
            });
        }
    }

    private static String detectMimeType(String fileName) {
        String lower = fileName.toLowerCase();
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".gif")) return "image/gif";
        return "image/jpeg";
    }
}
