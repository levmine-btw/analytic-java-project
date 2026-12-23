package ru.miet.geopopularity.gui;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Region;
import javafx.stage.Screen;
import ru.miet.geopopularity.web.WebServer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.Background;
import javafx.scene.layout.BackgroundFill;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.CornerRadii;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.stage.Stage;
import ru.miet.geopopularity.dto.DataPacket;
import ru.miet.geopopularity.dto.GeoLocation;
import ru.miet.geopopularity.dto.LocationSource;
import ru.miet.geopopularity.dto.ProductOffer;
import ru.miet.geopopularity.service.AddressGeocoder;
import ru.miet.geopopularity.service.DefaultLocationResolver;
import ru.miet.geopopularity.service.IpGeocoder;
import ru.miet.geopopularity.service.IpValidator;
import ru.miet.geopopularity.service.LocationResolver;
import ru.miet.geopopularity.service.StubIpValidator;
import ru.miet.geopopularity.util.AppErrLog;
import ru.miet.geopopularity.util.CityRegistry;
import ru.miet.geopopularity.util.MarketplaceCsvRepository;
import ru.miet.geopopularity.util.RandomPacketGenerator;
import ru.miet.geopopularity.web.GeneratedBatchStore;

public class JavaFXDashboardApp extends Application {

    // Буфер для лог-записей
    private static class LogEntry {
        final String device;
        final String message;
        final String category;
        LogEntry(String device, String message, String category) {
            this.device = device;
            this.message = message;
            this.category = category;
        }
    }

    private final List<LogEntry> pendingWarnings = new ArrayList<>();
    private final List<LogEntry> pendingErrors = new ArrayList<>();

    private AppErrLog errLog;
    private LocationResolver resolver;
    private volatile boolean isRunning = false;
    private Thread processingThread;
    
    // Состояние приложения (все данные вынесены сюда)
    private final DashboardState state = new DashboardState();
    
    // UI Components
    private TabPane tabPane;
    private ListView<String> warningsList;
    private ListView<String> errorsList;
    private TextField batchSizeField;
    private TextField conflictThresholdField;
    private Button startButton;
    private Button stopButton;
    private ComboBox<String> warningFilterCombo;
    private ComboBox<String> errorFilterCombo;
    private ImageView cityChartView;
    private Label warningStatsText;
    private Label errorStatsText;
    private InteractiveChartView stabilityChartView;
    private InteractiveChartView appActivityChartView;
    private boolean isGraphicsTabVisible = false;
    private TableView<ProductOffer> marketplaceCatalogTable;
    private javafx.collections.transformation.FilteredList<ProductOffer> filteredCatalogOffers;
    private ComboBox<String> marketplaceSeasonFilter;
    private ImageView seasonCategoryChart;
    private ImageView seasonShopRevenueChart;
    private Label marketplaceCatalogSummary;
    
    // Состояние переключателя вида графика
    private boolean isCumulativeView = true;
    private Label cumulativeModeLabel;
    private Label differentialModeLabel;
    
    // Карточки метрик для Statistics
    private VBox processedLabel;
    private VBox successRateLabel;
    private VBox warningsCountLabel;
    private VBox errorsCountLabel;
    private VBox topCityLabel;
    private VBox revenueLabel;
    private VBox productViewsLabel;
    private VBox cartAdditionsLabel;
    private VBox ordersLabel;
    private ProgressIndicator progressIndicator;
    private Label progressLabel;
    
    // Статус-бар
    private Label statusBarText;
    
    // Чекбокс для случайных пакетов с ошибками
    private CheckBox injectErrorsCheckBox;

    @Override
    public void start(Stage primaryStage) {
        errLog = new AppErrLog();
        primaryStage.setTitle("GeoPopularity Dashboard — Аналитика маркетплейса");
        
        // Основной контейнер с вкладками и статус-баром
        BorderPane root = new BorderPane();
        root.setStyle("-fx-background-color: #1e1e1e;");
        
        tabPane = new TabPane();
        tabPane.setStyle("-fx-background-color: #1e1e1e;");
        tabPane.setMinSize(0, 0);
        
        tabPane.getTabs().addAll(
            createStatisticsTab(),
            createWarningsTab(),
            createErrorsTab(),
            createGraphicsTab(),
            createMarketplaceTab(),
            createControlTab()
        );

        // Отслеживаем переключение вкладок для оптимизации отрисовки графиков
        tabPane.getSelectionModel().selectedItemProperty().addListener((obs, oldTab, newTab) -> {
            isGraphicsTabVisible = (newTab != null && "Graphics".equals(newTab.getText()));
            if (isGraphicsTabVisible) {
                updateAllCharts(); // Перерисовать при переходе на вкладку
            }
            if (newTab != null && "Marketplace".equals(newTab.getText())) {
                updateMarketplaceVisuals();
            }
        });
        
        root.setCenter(tabPane);
        
        // Статус-бар внизу
        HBox statusBar = createStatusBar();
        root.setBottom(statusBar);
        
        var screen = Screen.getPrimary().getVisualBounds();
        primaryStage.setMinWidth(Math.min(480, screen.getWidth()));
        primaryStage.setMinHeight(Math.min(380, screen.getHeight()));
        Scene scene = new Scene(root, Math.min(1400, screen.getWidth() * 0.94),
                Math.min(900, screen.getHeight() * 0.9));
        java.net.URL cssUrl = getClass().getResource("/css/dark-theme.css");
        if (cssUrl != null) {
            scene.getStylesheets().add(cssUrl.toExternalForm());
        }
        
        primaryStage.setScene(scene);
        primaryStage.show();
        try {
            state.catalogOffers.setAll(MarketplaceCsvRepository.loadOffers(Path.of("data", "products.csv")));
            updateMarketplaceCatalogFilter();
            updateMarketplaceVisuals();
        } catch (RuntimeException exception) {
            showError("Не удалось загрузить каталог маркетплейса: " + exception.getMessage());
        }
    }
    
    private HBox createStatusBar() {
        HBox statusBar = new HBox(15);
        statusBar.setPadding(new Insets(8, 15, 8, 15));
        statusBar.setAlignment(Pos.CENTER_LEFT);
        statusBar.setStyle("-fx-background-color: #2d2d2d; -fx-border-color: #3d3d3d; -fx-border-width: 1 0 0 0;");
        
        progressIndicator = new ProgressIndicator(0);
        progressIndicator.setProgress(0);
        progressIndicator.setStyle("-fx-accent: #0078d4;");
        progressIndicator.setPrefSize(20, 20);
        
        statusBarText = new Label("Готов к работе");
        statusBarText.setStyle("-fx-text-fill: #aaaaaa; -fx-font-size: 12px;");
        
        statusBarText.setMaxWidth(Double.MAX_VALUE);
        statusBarText.setWrapText(true);
        statusBarText.setMinWidth(0);
        HBox.setHgrow(statusBarText, Priority.ALWAYS);

        Hyperlink site = new Hyperlink("Открыть сайт ↗");
        site.setMinWidth(Region.USE_PREF_SIZE);
        site.setStyle("-fx-text-fill: #66bfff; -fx-font-size: 13px; -fx-underline: true;");
        site.setTooltip(new Tooltip(WebServer.LOCAL_URL));
        site.setOnAction(event -> getHostServices().showDocument(WebServer.LOCAL_URL));
        statusBar.getChildren().addAll(progressIndicator, statusBarText, site);
        return statusBar;
    }

    // ==================== UI BUILDERS ====================

    private Tab createStatisticsTab() {
        Tab tab = new Tab("Statistics");
        tab.setClosable(false);
        
        VBox content = new VBox(15);
        content.setPadding(new Insets(15));
        content.setStyle("-fx-background-color: #252525;");
        
        Label titleLabel = new Label("Обзор аналитики");
        titleLabel.setStyle("-fx-font-size: 18px; -fx-font-weight: bold; -fx-text-fill: #0078d4;");
        
        // Карточки метрик в адаптивной сетке
        GridPane metricsGrid = new GridPane();
        metricsGrid.setHgap(12);
        metricsGrid.setVgap(12);
        
        processedLabel = createMetricCard("Обработано", "0 / 0", "пакетов", "#0078d4");
        successRateLabel = createMetricCard("Успешность", "0%", "корректных пакетов", "#00cc66");
        warningsCountLabel = createMetricCard("Предупреждения", "0", "warnings", "#ffaa00");
        errorsCountLabel = createMetricCard("Ошибки", "0", "errors", "#ff4444");
        topCityLabel = createMetricCard("Топ город", "—", "по пакетам", "#9b59b6");
        revenueLabel = createMetricCard("Выручка", "0 руб.", "по заказам", "#1abc9c");
        productViewsLabel = createMetricCard("Просмотры товаров", "0", "действий", "#00cc66");
        cartAdditionsLabel = createMetricCard("Добавления в корзину", "0", "действий", "#ffaa00");
        ordersLabel = createMetricCard("Заказы", "0", "действий", "#9b59b6");
        
        metricsGrid.getChildren().addAll(processedLabel, successRateLabel, warningsCountLabel,
                errorsCountLabel, topCityLabel, revenueLabel, productViewsLabel, cartAdditionsLabel, ordersLabel);
        layoutMetrics(metricsGrid, 3);
        metricsGrid.widthProperty().addListener((obs, previous, width) -> {
            int columns = Math.max(1, Math.min(3, (int) ((width.doubleValue() + metricsGrid.getHgap())
                    / (260 + metricsGrid.getHgap()))));
            if (columns != metricsGrid.getColumnConstraints().size()) {
                layoutMetrics(metricsGrid, columns);
            }
        });

        Label metricExplanation = new Label(
                "Пакет трафика — одна запись traffic.csv; к ней может быть привязано несколько действий из telemetry.csv " +
                        "(связь по времени и IP). Поэтому просмотров может быть больше, чем событий. " +
                        "Счётчики считают строки действий, а quantity — единицы товара. При инъекции ошибок JavaFX " +
                        "дополнительно обрабатывает тестовые пакеты, сайт показывает только исходный батч."
        );
        metricExplanation.setWrapText(true);
        metricExplanation.setMinHeight(Region.USE_PREF_SIZE);
        metricExplanation.setStyle("-fx-text-fill: #aaaaaa; -fx-font-size: 11px; -fx-padding: 4 2 4 2;");

        // Прогресс-бар обработки
        HBox progressBox = new HBox(10);
        progressBox.setAlignment(Pos.CENTER_LEFT);
        Label progressTitle = new Label("Прогресс обработки:");
        progressTitle.setStyle("-fx-text-fill: #aaaaaa; -fx-font-size: 12px;");
        
        progressLabel = new Label("0%");
        progressLabel.setStyle("-fx-text-fill: #ffffff; -fx-font-size: 12px; -fx-font-weight: bold;");
        
        javafx.scene.control.ProgressBar progressBar = new javafx.scene.control.ProgressBar(0);
        progressBar.setStyle("-fx-accent: #0078d4;");
        progressBar.setPrefHeight(8);
        HBox.setHgrow(progressBar, Priority.ALWAYS);
        
        progressBox.getChildren().addAll(progressTitle, progressBar, progressLabel);
        
        // График по городам
        Label chartTitle = new Label("Распределение по городам");
        chartTitle.setStyle("-fx-text-fill: #ffffff; -fx-font-size: 14px; -fx-font-weight: bold;");
        
        cityChartView = new ImageView();
        cityChartView.setPreserveRatio(true);
        cityChartView.setStyle("-fx-background-color: #1e1e1e; -fx-border-color: #3d3d3d; -fx-border-radius: 5;");
        
        VBox chartContainer = new VBox(8, chartTitle, cityChartView);
        chartContainer.setMinWidth(0);
        cityChartView.fitWidthProperty().bind(Bindings.max(1, chartContainer.widthProperty().subtract(20)));
        chartContainer.setStyle("-fx-background-color: #2d2d2d; -fx-padding: 10; -fx-border-radius: 5;");
        
        content.getChildren().addAll(titleLabel, metricsGrid, metricExplanation, progressBox, chartContainer);
        
        ScrollPane scrollPane = new ScrollPane(content);
        scrollPane.setFitToWidth(true);
        scrollPane.setStyle("-fx-background-color: #252525;");
        tab.setContent(scrollPane);
        return tab;
    }
    
    private static void layoutMetrics(GridPane grid, int columns) {
        grid.getColumnConstraints().clear();
        for (int i = 0; i < columns; i++) {
            ColumnConstraints column = new ColumnConstraints();
            column.setPercentWidth(100.0 / columns);
            grid.getColumnConstraints().add(column);
        }
        for (int i = 0; i < grid.getChildren().size(); i++) {
            GridPane.setConstraints(grid.getChildren().get(i), i % columns, i / columns);
        }
    }

    private VBox createMetricCard(String title, String value, String subtitle, String color) {
        VBox card = new VBox(4);
        card.setPadding(new Insets(12));
        card.setAlignment(Pos.CENTER);
        card.setMinWidth(0);
        card.setStyle("-fx-background-color: #2d2d2d; -fx-background-radius: 8; -fx-border-color: " + color + "; -fx-border-width: 2; -fx-border-radius: 8;");
        
        Label titleLabel = new Label(title);
        titleLabel.setStyle("-fx-text-fill: #aaaaaa; -fx-font-size: 11px;");
        
        Label valueLabel = new Label(value);
        valueLabel.setStyle("-fx-text-fill: " + color + "; -fx-font-size: 22px; -fx-font-weight: bold;");
        
        Label subtitleLabel = new Label(subtitle);
        subtitleLabel.setStyle("-fx-text-fill: #666666; -fx-font-size: 10px;");
        
        for (Label label : List.of(titleLabel, valueLabel, subtitleLabel)) {
            label.setWrapText(true);
            label.setMaxWidth(Double.MAX_VALUE);
            label.setAlignment(Pos.CENTER);
            label.setMinHeight(Region.USE_PREF_SIZE);
            label.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
            card.getChildren().add(label);
        }
        return card;
    }

    private Tab createWarningsTab() {
        Tab tab = new Tab("Warnings");
        tab.setClosable(false);
        
        VBox content = new VBox(10);
        content.setPadding(new Insets(15));
        content.setStyle("-fx-background-color: #252525;");
        
        Label titleLabel = new Label("⚠ Предупреждения");
        titleLabel.setStyle("-fx-font-size: 18px; -fx-font-weight: bold; -fx-text-fill: #ffaa00;");
        
        HBox filterRow = new HBox(10);
        filterRow.setAlignment(Pos.CENTER_LEFT);
        Label filterLabel = new Label("Фильтр:");
        filterLabel.setStyle("-fx-text-fill: #ffffff; -fx-font-size: 12px;");
        
        warningFilterCombo = new ComboBox<>();
        warningFilterCombo.getItems().addAll("Все", "Только IP", "Только адрес", "Конфликт IP/Адрес");
        warningFilterCombo.setValue("Все");
        warningFilterCombo.setStyle("-fx-background-color: #333333; -fx-text-fill: #ffffff;");
        warningFilterCombo.setOnAction(e -> {
            String filter = warningFilterCombo.getValue();
            state.filteredWarnings.setPredicate(item -> filter.equals("Все") || item.substring(item.lastIndexOf("|") + 1).equals(filter));
        });
        filterRow.getChildren().addAll(filterLabel, warningFilterCombo);
        
        warningsList = new ListView<>();
        warningsList.setStyle("-fx-background-color: #1e1e1e; -fx-control-inner-background: #1e1e1e;");
        warningsList.setItems(state.filteredWarnings);
        warningsList.setCellFactory(list -> new ListCell<>() {
            {
                setWrapText(true);
                prefWidthProperty().bind(list.widthProperty().subtract(24));
            }

            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setStyle("");
                } else {
                    setText(item.contains("|") ? item.substring(0, item.lastIndexOf("|")) : item);
                    setStyle("-fx-text-fill: #ffaa00; -fx-font-family: 'Consolas'; -fx-font-size: 12px;");
                }
            }
        });
        VBox.setVgrow(warningsList, Priority.ALWAYS);
        
        warningStatsText = new Label("Всего: 0 | Конфликтов: 0 | Только IP: 0 | Только адрес: 0");
        warningStatsText.setWrapText(true);
        warningStatsText.setStyle("-fx-background-color: #1e1e1e; -fx-text-fill: #aaaaaa; -fx-font-size: 12px; -fx-padding: 10;");
        warningStatsText.setMaxWidth(Double.MAX_VALUE);
        
        content.getChildren().addAll(titleLabel, filterRow, warningsList);
        
        BorderPane mainLayout = new BorderPane();
        mainLayout.setCenter(content);
        mainLayout.setBottom(warningStatsText);
        mainLayout.setStyle("-fx-background-color: #252525;");
        
        tab.setContent(mainLayout);
        return tab;
    }

    private Tab createErrorsTab() {
        Tab tab = new Tab("Errors");
        tab.setClosable(false);
        
        VBox content = new VBox(10);
        content.setPadding(new Insets(15));
        content.setStyle("-fx-background-color: #252525;");
        
        Label titleLabel = new Label("✖ Ошибки");
        titleLabel.setStyle("-fx-font-size: 18px; -fx-font-weight: bold; -fx-text-fill: #ff4444;");
        
        HBox filterRow = new HBox(10);
        filterRow.setAlignment(Pos.CENTER_LEFT);
        Label filterLabel = new Label("Фильтр:");
        filterLabel.setStyle("-fx-text-fill: #ffffff; -fx-font-size: 12px;");
        
        errorFilterCombo = new ComboBox<>();
        errorFilterCombo.getItems().addAll("Все", "Оба null", "Невалидный IP", "Утечка IP", "Системные");
        errorFilterCombo.setValue("Все");
        errorFilterCombo.setStyle("-fx-background-color: #333333; -fx-text-fill: #ffffff;");
        errorFilterCombo.setOnAction(e -> {
            String filter = errorFilterCombo.getValue();
            state.filteredErrors.setPredicate(item -> filter.equals("Все") || item.substring(item.lastIndexOf("|") + 1).equals(filter));
        });
        filterRow.getChildren().addAll(filterLabel, errorFilterCombo);
        
        errorsList = new ListView<>();
        errorsList.setStyle("-fx-background-color: #1e1e1e; -fx-control-inner-background: #1e1e1e;");
        errorsList.setItems(state.filteredErrors);
        errorsList.setCellFactory(list -> new ListCell<>() {
            {
                setWrapText(true);
                prefWidthProperty().bind(list.widthProperty().subtract(24));
            }

            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setStyle("");
                } else {
                    setText(item.contains("|") ? item.substring(0, item.lastIndexOf("|")) : item);
                    setStyle("-fx-text-fill: #ff4444; -fx-font-family: 'Consolas'; -fx-font-size: 12px;");
                }
            }
        });
        VBox.setVgrow(errorsList, Priority.ALWAYS);
        
        errorStatsText = new Label("Всего: 0 | Невалидный IP: 0 | Оба null: 0 | Утечка IP: 0 | Системные: 0");
        errorStatsText.setWrapText(true);
        errorStatsText.setStyle("-fx-background-color: #1e1e1e; -fx-text-fill: #aaaaaa; -fx-font-size: 12px; -fx-padding: 10;");
        errorStatsText.setMaxWidth(Double.MAX_VALUE);
        
        content.getChildren().addAll(titleLabel, filterRow, errorsList);
        
        BorderPane mainLayout = new BorderPane();
        mainLayout.setCenter(content);
        mainLayout.setBottom(errorStatsText);
        mainLayout.setStyle("-fx-background-color: #252525;");
        
        tab.setContent(mainLayout);
        return tab;
    }

    private Tab createControlTab() {
        Tab tab = new Tab("Управление");
        tab.setClosable(false);
        
        VBox content = new VBox(20);
        content.setPadding(new Insets(30));
        content.setStyle("-fx-background-color: #252525;");
        content.setAlignment(Pos.CENTER);
        
        Label titleLabel = new Label("⚙ Управление обработкой");
        titleLabel.setStyle("-fx-font-size: 18px; -fx-font-weight: bold; -fx-text-fill: #0078d4;");
        
        // Панель настроек
        VBox settingsPanel = new VBox(15);
        settingsPanel.setPadding(new Insets(20));
        settingsPanel.setStyle("-fx-background-color: #2d2d2d; -fx-background-radius: 8; -fx-border-color: #3d3d3d; -fx-border-radius: 8;");
        settingsPanel.setMaxWidth(520);
        
        GridPane grid = new GridPane();
        grid.setHgap(15);
        grid.setVgap(15);
        grid.setAlignment(Pos.CENTER);
        
        Label batchSizeLabel = new Label("Размер батча:");
        batchSizeLabel.setStyle("-fx-text-fill: #ffffff; -fx-font-size: 14px;");
        batchSizeField = new TextField("500");
        batchSizeField.setPrefWidth(200);
        batchSizeField.setStyle("-fx-background-color: #3c3c3c; -fx-text-fill: #ffffff; -fx-padding: 5;");
        
        Label thresholdLabel = new Label("Порог конфликта (км):");
        thresholdLabel.setWrapText(true);
        thresholdLabel.setStyle("-fx-text-fill: #ffffff; -fx-font-size: 14px;");
        conflictThresholdField = new TextField("50");
        conflictThresholdField.setPrefWidth(200);
        conflictThresholdField.setStyle("-fx-background-color: #3c3c3c; -fx-text-fill: #ffffff; -fx-padding: 5;");
        
        grid.add(batchSizeLabel, 0, 0);
        grid.add(batchSizeField, 1, 0);
        grid.add(thresholdLabel, 0, 1);
        grid.add(conflictThresholdField, 1, 1);
        
        // Чекбокс для инъекции ошибок
        injectErrorsCheckBox = new CheckBox("Добавить случайные пакеты с ошибками (~20% от батча)");
        injectErrorsCheckBox.setWrapText(true);
        injectErrorsCheckBox.setStyle("-fx-text-fill: #ffffff; -fx-font-size: 13px;");
        injectErrorsCheckBox.setSelected(true);
        injectErrorsCheckBox.setPadding(new Insets(5, 0, 5, 0));
        
        VBox optionsBox = new VBox(10, grid, injectErrorsCheckBox);
        settingsPanel.getChildren().add(optionsBox);
        
        // Кнопки управления
        HBox buttonBox = new HBox(15);
        buttonBox.setAlignment(Pos.CENTER);
        
        startButton = new Button("▶ Старт");
        startButton.setPrefWidth(150);
        startButton.setPrefHeight(40);
        startButton.setStyle("-fx-background-color: #0078d4; -fx-text-fill: white; -fx-font-size: 14px; -fx-font-weight: bold; -fx-cursor: hand;");
        startButton.setOnAction(e -> startProcessing());
        
        stopButton = new Button("⏹ Стоп");
        stopButton.setPrefWidth(150);
        stopButton.setPrefHeight(40);
        stopButton.setDisable(true);
        stopButton.setStyle("-fx-background-color: #d44040; -fx-text-fill: white; -fx-font-size: 14px; -fx-font-weight: bold; -fx-cursor: hand;");
        stopButton.setOnAction(e -> stopProcessing());
        
        buttonBox.getChildren().addAll(startButton, stopButton);
        
        // Описание
        Label description = new Label("Настройте батч и нажмите Старт. Веб-аналитика показывает данные последнего обработанного батча.");
        description.setStyle("-fx-text-fill: #666666; -fx-font-size: 12px;");
        description.setWrapText(true);
        description.setMaxWidth(400);
        
        content.getChildren().addAll(titleLabel, settingsPanel, buttonBox, description);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setFitToHeight(true);
        content.setMinHeight(Region.USE_PREF_SIZE);
        tab.setContent(scroll);
        return tab;
    }

    private Tab createGraphicsTab() {
        Tab tab = new Tab("Graphics");
        tab.setClosable(false);
        
        VBox content = new VBox(15);
        content.setPadding(new Insets(15));
        content.setStyle("-fx-background-color: #252525;");
        
        Label titleLabel = new Label("📊 Графики анализа данных");
        titleLabel.setStyle("-fx-font-size: 18px; -fx-font-weight: bold; -fx-text-fill: #0078d4;");
        
        // Переключатель режима
        FlowPane modeSelector = new FlowPane(5, 5);
        modeSelector.setAlignment(Pos.CENTER_LEFT);
        Label modeTitle = new Label("Режим отображения:");
        modeTitle.setStyle("-fx-text-fill: #aaaaaa; -fx-font-size: 12px;");
        
        cumulativeModeLabel = new Label("Накопительный");
        cumulativeModeLabel.setStyle("-fx-text-fill: #ffffff; -fx-font-weight: bold; -fx-font-size: 13px; -fx-underline: true; -fx-cursor: hand; -fx-padding: 5 10 5 10;");
        cumulativeModeLabel.setOnMouseClicked(e -> switchToCumulativeMode(true));
        
        
        differentialModeLabel = new Label("Дифференциальный");
        differentialModeLabel.setStyle("-fx-text-fill: #aaaaaa; -fx-font-size: 13px; -fx-cursor: hand; -fx-padding: 5 10 5 10;");
        differentialModeLabel.setOnMouseClicked(e -> switchToCumulativeMode(false));
        
        modeSelector.getChildren().addAll(modeTitle, cumulativeModeLabel, differentialModeLabel);
        
        // График стабильности
        VBox stabilityPanel = new VBox(8);
        stabilityPanel.setPadding(new Insets(10));
        stabilityPanel.setStyle("-fx-background-color: #2d2d2d; -fx-background-radius: 8; -fx-border-color: #3d3d3d; -fx-border-radius: 8;");
        
        Label stabilityLabel = new Label("Стабильность обработки");
        stabilityLabel.setStyle("-fx-text-fill: #ffffff; -fx-font-weight: bold; -fx-font-size: 14px;");
        
        stabilityChartView = new InteractiveChartView();
        stabilityChartView.setStyle("-fx-background-color: #1e1e1e;");
        stabilityChartView.setPrefSize(1200, 400);
        stabilityPanel.getChildren().addAll(stabilityLabel, stabilityChartView);
        
        // График активности
        VBox activityPanel = new VBox(8);
        activityPanel.setPadding(new Insets(10));
        activityPanel.setStyle("-fx-background-color: #2d2d2d; -fx-background-radius: 8; -fx-border-color: #3d3d3d; -fx-border-radius: 8;");
        
        Label appActivityLabel = new Label("Активность на маркетплейсе");
        appActivityLabel.setStyle("-fx-text-fill: #ffffff; -fx-font-weight: bold; -fx-font-size: 14px;");
        
        appActivityChartView = new InteractiveChartView();
        appActivityChartView.setStyle("-fx-background-color: #1e1e1e;");
        appActivityChartView.setPrefSize(1200, 400);
        activityPanel.getChildren().addAll(appActivityLabel, appActivityChartView);
        
        content.getChildren().addAll(titleLabel, modeSelector, stabilityPanel, activityPanel);
        
        ScrollPane scrollPane = new ScrollPane(content);
        scrollPane.setFitToWidth(true);
        scrollPane.setFitToHeight(false);
        scrollPane.setStyle("-fx-background-color: #252525;");
        
        tab.setContent(scrollPane);
        return tab;
    }

    private Tab createMarketplaceTab() {
        Tab tab = new Tab("Marketplace");
        tab.setClosable(false);

        VBox content = new VBox(14);
        content.setPadding(new Insets(16));
        content.setStyle("-fx-background-color: #252525;");
        
        Label title = new Label("🛒 Каталог и аналитика маркетплейса");
        title.setStyle("-fx-font-size: 18px; -fx-font-weight: bold; -fx-text-fill: #0078d4;");
        
        // Панель фильтров
        HBox filterRow = new HBox(10);
        filterRow.setAlignment(Pos.CENTER_LEFT);
        Label seasonLabel = new Label("Сезон:");
        seasonLabel.setStyle("-fx-text-fill: #ffffff;");
        marketplaceSeasonFilter = new ComboBox<>();
        marketplaceSeasonFilter.getItems().addAll("Все сезоны", "лето", "зима", "межсезонье", "круглогодичный");
        marketplaceSeasonFilter.setValue("Все сезоны");
        marketplaceSeasonFilter.setStyle("-fx-background-color: #333333; -fx-text-fill: #ffffff;");
        marketplaceSeasonFilter.setOnAction(event -> {
            updateMarketplaceCatalogFilter();
            updateMarketplaceVisuals();
        });
        filterRow.getChildren().addAll(seasonLabel, marketplaceSeasonFilter);

        marketplaceCatalogSummary = new Label("Предложений каталога: 0 | Событий телеметрии: 0");
        marketplaceCatalogSummary.setWrapText(true);
        marketplaceCatalogSummary.setStyle("-fx-text-fill: #aaaaaa; -fx-font-size: 12px;");
        
        // Таблица каталога
        marketplaceCatalogTable = new TableView<>();
        filteredCatalogOffers = new javafx.collections.transformation.FilteredList<>(state.catalogOffers, offer -> true);
        marketplaceCatalogTable.setItems(filteredCatalogOffers);
        marketplaceCatalogTable.setPrefHeight(200);
        marketplaceCatalogTable.setMinWidth(0);
        marketplaceCatalogTable.setStyle("-fx-background-color: #1e1e1e; -fx-control-inner-background: #1e1e1e;");
        marketplaceCatalogTable.getColumns().addAll(
                textColumn("Товар", 230, ProductOffer::productName),
                textColumn("Категория", 190, ProductOffer::category),
                textColumn("Магазин", 180, ProductOffer::shopName),
                textColumn("Цена", 120, offer -> offer.price().toPlainString() + " руб."),
                textColumn("Сезон", 150, ProductOffer::season)
        );

        // При нехватке места прокручиваем только таблицу, сохраняя ширину столбцов.
        double minTableWidth = marketplaceCatalogTable.getColumns().stream()
                .mapToDouble(TableColumn::getMinWidth).sum() + 24;
        marketplaceCatalogTable.widthProperty().addListener((obs, previous, width) -> {
            marketplaceCatalogTable.setColumnResizePolicy(width.doubleValue() < minTableWidth
                    ? TableView.UNCONSTRAINED_RESIZE_POLICY
                    : TableView.CONSTRAINED_RESIZE_POLICY_ALL_COLUMNS);
        });

        // Контейнеры для графиков с placeholder'ами
        VBox categoryChartContainer = new VBox();
        categoryChartContainer.setAlignment(Pos.CENTER);
        categoryChartContainer.setPrefSize(1200, 420);
        categoryChartContainer.setStyle("-fx-background-color: #1e1e1e; -fx-border-color: #3d3d3d; -fx-border-radius: 5;");
        Label categoryPlaceholder = new Label("📈 Диаграмма действий по категориям появится после обработки пакетов");
        categoryPlaceholder.setWrapText(true);
        categoryPlaceholder.setStyle("-fx-text-fill: #ffffff; -fx-font-size: 14px;");
        categoryChartContainer.getChildren().add(categoryPlaceholder);
        categoryChartContainer.setId("categoryChartContainer");

        VBox shopChartContainer = new VBox();
        shopChartContainer.setAlignment(Pos.CENTER);
        shopChartContainer.setPrefSize(1200, 420);
        shopChartContainer.setStyle("-fx-background-color: #1e1e1e; -fx-border-color: #3d3d3d; -fx-border-radius: 5;");
        Label shopPlaceholder = new Label("💰 Диаграмма выручки магазинов появится после обработки пакетов");
        shopPlaceholder.setWrapText(true);
        shopPlaceholder.setStyle("-fx-text-fill: #ffffff; -fx-font-size: 14px;");
        shopChartContainer.getChildren().add(shopPlaceholder);
        shopChartContainer.setId("shopChartContainer");

        seasonCategoryChart = new ImageView();
        categoryChartContainer.setMinWidth(0);
        seasonCategoryChart.fitWidthProperty().bind(Bindings.max(1, categoryChartContainer.widthProperty().subtract(2)));
        seasonCategoryChart.setFitHeight(420);
        seasonCategoryChart.setPreserveRatio(true);
        seasonShopRevenueChart = new ImageView();
        shopChartContainer.setMinWidth(0);
        seasonShopRevenueChart.fitWidthProperty().bind(Bindings.max(1, shopChartContainer.widthProperty().subtract(2)));
        seasonShopRevenueChart.setFitHeight(420);
        seasonShopRevenueChart.setPreserveRatio(true);

        content.getChildren().addAll(title, filterRow, marketplaceCatalogSummary, marketplaceCatalogTable,
                categoryChartContainer, shopChartContainer);
        
        ScrollPane scrollPane = new ScrollPane(content);
        scrollPane.setFitToWidth(true);
        scrollPane.setStyle("-fx-background-color: #252525;");
        tab.setContent(scrollPane);
        return tab;
    }

    private TableColumn<ProductOffer, String> textColumn(
            String title, double minWidth,
            java.util.function.Function<ProductOffer, String> value
    ) {
        TableColumn<ProductOffer, String> column = new TableColumn<>(title);
        column.setMinWidth(minWidth);
        column.setPrefWidth(minWidth);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(value.apply(cell.getValue())));
        return column;
    }

    private void updateMarketplaceCatalogFilter() {
        if (marketplaceCatalogTable == null) {
            return;
        }
        String selectedSeason = marketplaceSeasonFilter.getValue();
        filteredCatalogOffers.setPredicate(offer -> "Все сезоны".equals(selectedSeason)
                || selectedSeason.equals(offer.season()));
    }

    private void updateMarketplaceVisuals() {
        if (marketplaceSeasonFilter == null || marketplaceCatalogSummary == null) {
            return;
        }
        String season = marketplaceSeasonFilter.getValue();
        long offerCount = state.catalogOffers.stream()
                .filter(offer -> "Все сезоны".equals(season) || season.equals(offer.season()))
                .count();
        marketplaceCatalogSummary.setText(String.format(
                "Предложений: %d | Событий телеметрии: %d",
                offerCount,
                state.productInteractions.size()
        ));

        // Обновляем график по категориям
        Image categoryImage = ChartFactory.createSeasonCategoryChart(state.productInteractions, season);
        if (categoryImage != null) {
            seasonCategoryChart.setImage(categoryImage);
            VBox container = (VBox) tabPane.getScene().getRoot().lookup("#categoryChartContainer");
            if (container != null && !container.getChildren().contains(seasonCategoryChart)) {
                container.getChildren().clear();
                container.getChildren().add(seasonCategoryChart);
            }
        }

        // Обновляем график по выручке магазинов
        Image shopImage = ChartFactory.createSeasonShopRevenueChart(state.productInteractions, season);
        if (shopImage != null) {
            seasonShopRevenueChart.setImage(shopImage);
            VBox container = (VBox) tabPane.getScene().getRoot().lookup("#shopChartContainer");
            if (container != null && !container.getChildren().contains(seasonShopRevenueChart)) {
                container.getChildren().clear();
                container.getChildren().add(seasonShopRevenueChart);
            }
        }
    }

    // ==================== LOGIC & PROCESSING ====================

    private void startProcessing() {
        int batchSize;
        int conflictThreshold;
        try {
            batchSize = Integer.parseInt(batchSizeField.getText().trim());
            conflictThreshold = Integer.parseInt(conflictThresholdField.getText().trim());
        } catch (NumberFormatException exception) {
            showError("Размер батча и порог конфликта должны быть целыми числами.");
            return;
        }
        if (batchSize <= 0 || conflictThreshold < 0) {
            showError("Размер батча должен быть больше нуля, а порог конфликта — неотрицательным.");
            return;
        }

        isRunning = true;
        startButton.setDisable(true);
        stopButton.setDisable(false);
        
        processingThread = new Thread(() -> {
            try {
                processBatch(batchSize, conflictThreshold);
            } catch (Exception e) {
                Platform.runLater(() -> showError("Ошибка: " + e.getMessage()));
                e.printStackTrace();
            } finally {
                Platform.runLater(() -> {
                    isRunning = false;
                    startButton.setDisable(false);
                    stopButton.setDisable(true);
                });
            }
        });
        processingThread.setDaemon(true);
        processingThread.start();
    }

    private void stopProcessing() {
        isRunning = false;
        if (processingThread != null) {
            processingThread.interrupt();
        }
    }

    private void processBatch(int batchSize, int conflictThreshold) {
        AtomicInteger warningCount = new AtomicInteger(0);
        AtomicInteger errorCount = new AtomicInteger(0);
        AtomicInteger scenarioMatchCount = new AtomicInteger(0);
        AtomicInteger scenarioIpOnlyCount = new AtomicInteger(0);
        AtomicInteger scenarioAddrOnlyCount = new AtomicInteger(0);
        AtomicInteger scenarioConflictCount = new AtomicInteger(0);
        AtomicInteger scenarioInvalidIpCount = new AtomicInteger(0);
        AtomicInteger scenarioBothNullCount = new AtomicInteger(0);
        AtomicInteger scenarioIpLeakCount = new AtomicInteger(0);

        Platform.runLater(() -> {
            state.reset();
            state.warningsData.clear();
            state.errorsData.clear();
            if (stabilityChartView != null) stabilityChartView.resetZoom();
            if (appActivityChartView != null) appActivityChartView.resetZoom();

            // Очищаем буферы
            pendingWarnings.clear();
            pendingErrors.clear();
            
            // Сбрасываем прогресс
            if (progressIndicator != null) progressIndicator.setProgress(0);
            if (progressLabel != null) progressLabel.setText("0%");
            if (statusBarText != null) statusBarText.setText("Запуск обработки...");
        });
        
        IpValidator ipValidator = new StubIpValidator();
        CityRegistry cityRegistry = new CityRegistry(Path.of("data", "cities.csv"));
        simulator.GeoIpResolver geoIpResolver = new simulator.SyntheticGeoIpResolver(cityRegistry);
        IpGeocoder ipGeocoder = ipAddress -> {
            return convertSimulatorLocation(geoIpResolver.resolve(ipAddress));
        };
        
        AddressGeocoder addressGeocoder = address -> {
            if (address == null || address.isBlank()) {
                return null;
            }
            return cityRegistry.getCities().stream()
                    .filter(city -> address.contains(city.city()))
                    .max(java.util.Comparator.comparingInt(city -> city.city().length()))
                    .map(city -> new GeoLocation(
                            "Россия", city.region(), null, city.city(), null,
                            city.latitude(), city.longitude(), LocationSource.FROM_ADDRESS
                    ))
                    .orElse(null);
        };
        resolver = new DefaultLocationResolver(ipValidator, ipGeocoder, addressGeocoder, errLog);
        ((DefaultLocationResolver) resolver).setConflictThresholdMeters(conflictThreshold * 1000.0);
        
        MarketplaceCsvRepository.BatchData batch = MarketplaceCsvRepository.loadBatch(
                Path.of("data", "traffic.csv"),
                Path.of("data", "telemetry.csv"),
                Path.of("data", "products.csv"),
                batchSize
        );
        GeneratedBatchStore.getInstance().publish(batch);
        List<DataPacket> csvPackets = batch.packets();
        
        // Если включена инъекция ошибок, добавляем случайные пакеты с проблемами
        boolean injectErrors = injectErrorsCheckBox.isSelected();
        List<DataPacket> packets;
        if (injectErrors) {
            int errorCountToInject = Math.max(20, batchSize / 5); // ~20% от батча
            RandomPacketGenerator generator = new RandomPacketGenerator();
            List<DataPacket> errorPackets = generator.generate(errorCountToInject);
            
            // Перемешиваем: вставляем случайные пакеты между CSV данными
            List<DataPacket> mixedPackets = new ArrayList<>(csvPackets.size() + errorPackets.size());
            java.util.Collections.shuffle(errorPackets);
            int errorIdx = 0;
            int interval = Math.max(1, csvPackets.size() / errorPackets.size());
            
            for (int i = 0; i < csvPackets.size() && isRunning; i++) {
                mixedPackets.add(csvPackets.get(i));
                if (errorIdx < errorPackets.size() && i % interval == 0 && i > 0) {
                    mixedPackets.add(errorPackets.get(errorIdx++));
                }
            }
            // Добавляем оставшиеся
            while (errorIdx < errorPackets.size()) {
                mixedPackets.add(errorPackets.get(errorIdx++));
            }
            
            packets = mixedPackets;
            System.out.println("[INJECT] Добавлено " + errorCountToInject + " пакетов с ошибками. Всего: " + packets.size());
        } else {
            packets = csvPackets;
        }
        
        List<ProductOffer> catalogOffers = MarketplaceCsvRepository.loadOffers(Path.of("data", "products.csv"));
        Platform.runLater(() -> {
            state.catalogOffers.setAll(catalogOffers);
            updateMarketplaceCatalogFilter();
            updateMarketplaceVisuals();
        });
        
        long startTime = System.currentTimeMillis();

        // Вычисляем параметры для плавного UI (без задержки на каждый пакет)
        int updateInterval = BatchUpdateCalculator.calculateUpdateInterval(packets.size());
        long stepDelay = BatchUpdateCalculator.calculateStepDelay(packets.size(), updateInterval);

        System.out.println("[OPTIMIZATION] " + BatchUpdateCalculator.describeStrategy(packets.size(), updateInterval, stepDelay));
        
        for (int i = 0; i < packets.size() && isRunning; i++) {
            DataPacket packet = packets.get(i);
            
        try {
            boolean hasInvalidIp = packet.ipAddress() != null && !ipValidator.isValid(packet.ipAddress());
            boolean bothNull = packet.ipAddress() == null && packet.rawAddress() == null;
            
            if (hasInvalidIp) {
                pendingErrors.add(new LogEntry(packet.deviceId(), "Невалидный IP-адрес: " + packet.ipAddress(), "Невалидный IP"));
                errorCount.incrementAndGet();
                scenarioInvalidIpCount.incrementAndGet();
                continue;
            }
            
            if (bothNull) {
                pendingErrors.add(new LogEntry(packet.deviceId(), "Ошибка: отсутствуют и IP, и адрес", "Оба null"));
                errorCount.incrementAndGet();
                scenarioBothNullCount.incrementAndGet();
                continue;
            }
            
            if (checkIpLeak(packet)) {
                scenarioIpLeakCount.incrementAndGet();
                pendingErrors.add(new LogEntry(packet.deviceId(), "Обнаружена утечка IP-адреса в непредназначенные поля пакета", "Утечка IP"));
                errorCount.incrementAndGet();
            }
            
            // Определяем сценарий ДО resolver, чтобы не делать лишнюю работу
            // Только если пакет не был пропущен (bothNull/invalidIp)
            if (packet.ipAddress() != null && packet.rawAddress() == null) {
                scenarioIpOnlyCount.incrementAndGet();
                pendingWarnings.add(new LogEntry(packet.deviceId(), "Отсутствует адрес, используется только IP: " + packet.ipAddress(), "Только IP"));
                warningCount.incrementAndGet();
            } else if (packet.ipAddress() == null && packet.rawAddress() != null) {
                scenarioAddrOnlyCount.incrementAndGet();
                pendingWarnings.add(new LogEntry(packet.deviceId(), "Отсутствует IP, используется только адрес: " + packet.rawAddress(), "Только адрес"));
                warningCount.incrementAndGet();
            } else if (packet.ipAddress() != null && packet.rawAddress() != null) {
                // Оба есть — это нормальный сценарий, warning не нужен до resolver
            }
            
            GeoLocation location = resolver.resolve(packet);
            String city = location.city();
            
            // БЕЗОПАСНОЕ и быстрое обновление без Platform.runLater
            // Пропускаем "Unknown" — это значит геокодирование не определило город
            if (!"Unknown".equals(city)) {
                state.cityStats.merge(city, 1, Integer::sum);
            }
            packet.productInteractions().forEach(interaction -> {
                state.productInteractions.add(interaction);
                String productKey = interaction.offer().productName();
                if ("product_views".equals(interaction.action())) {
                    state.productViewStats.merge(productKey, 1, Integer::sum);
                } else if ("orders".equals(interaction.action())) {
                    state.shopOrderRevenue.merge(
                            interaction.offer().shopName(),
                            interaction.offer().price().multiply(java.math.BigDecimal.valueOf(interaction.quantity())),
                            java.math.BigDecimal::add
                    );
                }
            });
            
            if (location.source() == LocationSource.IP_AND_ADDRESS_CONFLICT) {
                pendingWarnings.add(new LogEntry(packet.deviceId(), "Несовпадение локации: IP=" + packet.ipAddress() + ", адрес=" + packet.rawAddress(), "Конфликт IP/Адрес"));
                warningCount.incrementAndGet();
                scenarioConflictCount.incrementAndGet();
            } else if (packet.ipAddress() != null && packet.rawAddress() != null) {
                scenarioMatchCount.incrementAndGet();
            }
            
        } catch (Exception e) {
            pendingErrors.add(new LogEntry(packet.deviceId(), e.getMessage(), "Системная ошибка"));
            errorCount.incrementAndGet();
        }

            // updateInterval = BatchUpdateCalculator.calculateUpdateInterval(packets.size(), delayPerPacket);
            // System.out.println("[DEBUG] totalPackets=" + packets.size() + ", delayPerPacket=" + delayPerPacket + ", updateInterval=" + updateInterval);
            
            if ((i + 1) % updateInterval == 0) {
                final int finalI = i + 1;
                
                // Собираем данные для графиков
                state.processedPackets.add(finalI);
                state.cumulativeWarnings.add(warningCount.get());
                state.cumulativeErrors.add(errorCount.get());
                
                state.appProcessedPackets.add(finalI);
                int calcSum = 0, galSum = 0, dbSum = 0;
                
                int startJ = Math.max(0, i - updateInterval + 1);
                for (int j = startJ; j <= i; j++) {
                    Map<String, Integer> usage = packets.get(j).moduleUsage();
                    calcSum += usage.getOrDefault("product_views", 0);
                    galSum += usage.getOrDefault("cart_additions", 0);
                    dbSum += usage.getOrDefault("orders", 0);
                }
                
                int prevCalc = state.productViews.isEmpty() ? 0 : state.productViews.get(state.productViews.size() - 1);
                int prevGal = state.cartAdditions.isEmpty() ? 0 : state.cartAdditions.get(state.cartAdditions.size() - 1);
                int prevDb = state.orders.isEmpty() ? 0 : state.orders.get(state.orders.size() - 1);
                
                state.productViews.add(prevCalc + calcSum);
                state.cartAdditions.add(prevGal + galSum);
                state.orders.add(prevDb + dbSum);
                
                // Сбрасываем буферы лог-записей в локальные копии
                final List<LogEntry> warningsToFlush = new ArrayList<>(pendingWarnings);
                final List<LogEntry> errorsToFlush = new ArrayList<>(pendingErrors);
                pendingWarnings.clear();
                pendingErrors.clear();
                
                final String timestamp = new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date());
                
                // === ПЛАВНАЯ ЗАДЕРЖКА ТОЛЬКО В МОМЕНТ ОБНОВЛЕНИЯ UI ===
                try {
                    Thread.sleep(stepDelay);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
                
                Platform.runLater(() -> {
                    if (!warningsToFlush.isEmpty()) {
                        for (LogEntry entry : warningsToFlush) {
                            state.warningsData.add(String.format("[%s] %s: %s |%s", 
                                timestamp, entry.device, entry.message, entry.category));
                        }
                    }
                    if (!errorsToFlush.isEmpty()) {
                        for (LogEntry entry : errorsToFlush) {
                            state.errorsData.add(String.format("[%s] %s: %s |%s", 
                                timestamp, entry.device, entry.message, entry.category));
                        }
                    }
                    
                    updateStatistics(finalI, packets.size(), warningCount.get(), errorCount.get(),
                            scenarioMatchCount.get(), scenarioIpOnlyCount.get(), scenarioAddrOnlyCount.get(),
                            scenarioConflictCount.get(), scenarioInvalidIpCount.get(), scenarioBothNullCount.get(),
                            scenarioIpLeakCount.get());
                });
            }
        }

        // === ЗАВЕРШЕНИЕ ОБРАБОТКИ ===

        // 1. Забираем остатки из буферов
        final List<LogEntry> remainingWarnings = new ArrayList<>(pendingWarnings);
        final List<LogEntry> remainingErrors = new ArrayList<>(pendingErrors);
        pendingWarnings.clear();
        pendingErrors.clear();

        long endTime = System.currentTimeMillis();
        final long processingTime = endTime - startTime;

        // === ПЛАВНАЯ ЗАДЕРЖКА ДЛЯ ПОСЛЕДНЕГО ШАГА ===
        try {
            Thread.sleep(stepDelay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        // 2. Отправляем всё в UI-поток
        Platform.runLater(() -> {
            if (!remainingWarnings.isEmpty()) {
                String timestamp = new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date());
                for (LogEntry entry : remainingWarnings) {
                    state.warningsData.add(String.format("[%s] %s: %s |%s", 
                        timestamp, entry.device, entry.message, entry.category));
                }
            }
            
            if (!remainingErrors.isEmpty()) {
                String timestamp = new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date());
                for (LogEntry entry : remainingErrors) {
                    state.errorsData.add(String.format("[%s] %s: %s |%s", 
                        timestamp, entry.device, entry.message, entry.category));
                }
            }
            
            // 3. Финальное обновление статистики
            updateStatistics(packets.size(), packets.size(), warningCount.get(), errorCount.get(),
                    scenarioMatchCount.get(), scenarioIpOnlyCount.get(), scenarioAddrOnlyCount.get(),
                    scenarioConflictCount.get(), scenarioInvalidIpCount.get(), scenarioBothNullCount.get(),
                    scenarioIpLeakCount.get());
            updateProductActionStatistics(packets);
            
            // 4. Обновляем статус-бар с временем
            Platform.runLater(() -> {
                if (statusBarText != null) {
                    statusBarText.setText(String.format("Обработка завершена за %d мс | Пакетов: %d | Warnings: %d | Errors: %d",
                            processingTime, packets.size(), warningCount.get(), errorCount.get()));
                }
                if (progressIndicator != null) {
                    progressIndicator.setProgress(1);
                }
                if (progressLabel != null) {
                    progressLabel.setText("100%");
                }
            });
        });
        
        // 5. Выводим адрес сайта с актуальной статистикой в консоль
        System.out.println("\n========================================");
        System.out.println("  ✅ Обработка завершена за " + processingTime + " мс");
        System.out.println("  📦 Пакетов: " + packets.size() + " | Warnings: " + warningCount.get() + " | Errors: " + errorCount.get());
        System.out.println("  🌐  Сайт с данными: " + WebServer.LOCAL_URL);
        System.out.println("========================================\n");
    }

    private void updateStatistics(int processed, int totalPackets, int warnings, int errors,
                                int match, int ipOnly, int addrOnly, int conflict, 
                                int invalidIp, int bothNull, int ipLeak) {
        
        // Обновляем карточки метрик
        Platform.runLater(() -> {
            // Обработано пакетов
            updateMetricCard(processedLabel, String.format("%d / %d", processed, totalPackets));
            
            // Успешность
            int success = match + ipOnly + addrOnly + conflict;
            double successRate = totalPackets > 0 ? 100.0 * success / totalPackets : 0.0;
            updateMetricCard(successRateLabel, String.format("%.1f%%", successRate));
            
            // Предупреждения
            updateMetricCard(warningsCountLabel, String.valueOf(warnings));
            
            // Ошибки
            updateMetricCard(errorsCountLabel, String.valueOf(errors));
            
            // Топ город
            String topCity = state.cityStats.entrySet().stream()
                    .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                    .limit(1)
                    .findFirst()
                    .map(Map.Entry::getKey)
                    .orElse("—");
            updateMetricCard(topCityLabel, topCity);
            
            // Выручка
            java.math.BigDecimal totalRevenue = state.shopOrderRevenue.values().stream()
                    .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
            updateMetricCard(revenueLabel, String.format("%s руб.", totalRevenue.toPlainString()));
            
            // Прогресс
            double progress = totalPackets > 0 ? (double) processed / totalPackets : 0;
            if (progressIndicator != null) {
                progressIndicator.setProgress(progress);
            }
            if (progressLabel != null) {
                progressLabel.setText(String.format("%.0f%%", progress * 100));
            }
            
            // Статус-бар
            if (statusBarText != null) {
                statusBarText.setText(String.format("Обработано: %d/%d пакетов | Успешность: %.1f%% | Warnings: %d | Errors: %d",
                        processed, totalPackets, successRate, warnings, errors));
            }
        });

        // Обновляем график по городам
        Image cityChartImage = ChartFactory.createCityBarChartImage(state.cityStats);
        if (cityChartView != null && cityChartImage != null) {
            cityChartView.setImage(cityChartImage);
        }

        // Обновляем графики только если вкладка активна
        if (isGraphicsTabVisible) {
            updateAllCharts();
        }

        // Обновляем мини-статистику Warnings
        if (warningStatsText != null) {
            warningStatsText.setText(String.format(
                "Всего: %d | Конфликтов: %d | Только IP: %d | Только адрес: %d",
                warnings, conflict, ipOnly, addrOnly));
        }
        
        // Обновляем мини-статистику Errors
        if (errorStatsText != null) {
            int systemicErrors = errors - invalidIp - bothNull - ipLeak;
            errorStatsText.setText(String.format(
                "Всего: %d | Невалидный IP: %d | Оба null: %d | Утечка IP: %d | Системные: %d",
                errors, invalidIp, bothNull, ipLeak, systemicErrors));
        }
        if (tabPane.getSelectionModel().getSelectedItem() != null
                && "Marketplace".equals(tabPane.getSelectionModel().getSelectedItem().getText())) {
            Platform.runLater(this::updateMarketplaceVisuals);
        }
    }
    
    private void updateMetricCard(VBox card, String value) {
        if (card == null || card.getChildren().size() < 2) return;
        Label valueLabel = (Label) card.getChildren().get(1);
        valueLabel.setText(value);
    }

    private void updateProductActionStatistics(List<DataPacket> packets) {
        long views = packets.stream()
                .flatMap(packet -> packet.productInteractions().stream())
                .filter(interaction -> "product_views".equals(interaction.action()))
                .count();
        long cartAdditions = packets.stream()
                .flatMap(packet -> packet.productInteractions().stream())
                .filter(interaction -> "cart_additions".equals(interaction.action()))
                .count();
        long orders = packets.stream()
                .flatMap(packet -> packet.productInteractions().stream())
                .filter(interaction -> "orders".equals(interaction.action()))
                .count();

        updateMetricCard(productViewsLabel, String.valueOf(views));
        updateMetricCard(cartAdditionsLabel, String.valueOf(cartAdditions));
        updateMetricCard(ordersLabel, String.valueOf(orders));
    }

    private void updateAllCharts() {
        if (stabilityChartView != null && !state.processedPackets.isEmpty()) {
            stabilityChartView.initialize(
                state.processedPackets.stream().map(Double::valueOf).toList(),
                List.of(
                    state.cumulativeWarnings.stream().map(Double::valueOf).toList(),
                    state.cumulativeErrors.stream().map(Double::valueOf).toList()
                ),
                List.of("Предупреждения", "Ошибки"),
                ChartFactory.createStabilityChartGenerator(state.processedPackets, state.cumulativeWarnings, state.cumulativeErrors, isCumulativeView)
            );
        }
        
        if (appActivityChartView != null && !state.appProcessedPackets.isEmpty()) {
            appActivityChartView.initialize(
                state.appProcessedPackets.stream().map(Double::valueOf).toList(),
                List.of(
                state.productViews.stream().map(Double::valueOf).toList(),
                state.cartAdditions.stream().map(Double::valueOf).toList(),
                state.orders.stream().map(Double::valueOf).toList()
                ),
                List.of("Просмотры товаров", "Добавления в корзину", "Заказы"),
                ChartFactory.createAppActivityChartGenerator(state.appProcessedPackets, state.productViews, state.cartAdditions, state.orders, isCumulativeView)
            );
        }
    }

    private void updateModeLabelsStyle() {
        if (cumulativeModeLabel != null) {
            cumulativeModeLabel.setStyle(isCumulativeView ? 
                "-fx-text-fill: #ffffff; -fx-font-weight: bold; -fx-font-size: 13px; -fx-underline: true; -fx-cursor: hand; -fx-padding: 5 10 5 10;" :
                "-fx-text-fill: #aaaaaa; -fx-font-size: 13px; -fx-cursor: hand; -fx-padding: 5 10 5 10;");
        }
        if (differentialModeLabel != null) {
            differentialModeLabel.setStyle(!isCumulativeView ? 
                "-fx-text-fill: #ffffff; -fx-font-weight: bold; -fx-font-size: 13px; -fx-underline: true; -fx-cursor: hand; -fx-padding: 5 10 5 10;" :
                "-fx-text-fill: #aaaaaa; -fx-font-size: 13px; -fx-cursor: hand; -fx-padding: 5 10 5 10;");
        }
    }

    private void switchToCumulativeMode(boolean cumulative) {
        if (isCumulativeView == cumulative) return;
        isCumulativeView = cumulative;
        updateModeLabelsStyle();
        updateAllCharts();
    }

    private void showError(String message) {
        Alert alert = new Alert(Alert.AlertType.ERROR);
        alert.setTitle("Ошибка");
        alert.setHeaderText(null);
        alert.setContentText(message);
        alert.showAndWait();
    }

    private GeoLocation convertSimulatorLocation(simulator.GeoLocation simLocation) {
        if (simLocation == null) return GeoLocation.unknown();
        return new GeoLocation("Россия", simLocation.region(), null, simLocation.city(), null, simLocation.latitude(), simLocation.longitude(), LocationSource.FROM_IP);
    }

    private boolean checkIpLeak(DataPacket packet) {
        if (packet == null || packet.ipAddress() == null) return false;
        String ipPattern = "\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}";
        String ipValue = packet.ipAddress();
        
        try {
            for (java.lang.reflect.Field field : packet.getClass().getDeclaredFields()) {
                field.setAccessible(true);
                if (field.getName().equals("ipAddress")) continue;
                
                Object value = field.get(packet);
                if (value == null) continue;
                
                if (value instanceof String strValue && (strValue.contains(ipValue) || strValue.matches(".*" + ipPattern + ".*"))) {
                    return true;
                }
                if (value instanceof Map<?, ?> mapValue) {
                    for (Map.Entry<?, ?> entry : mapValue.entrySet()) {
                        String keyStr = String.valueOf(entry.getKey());
                        String valStr = String.valueOf(entry.getValue());
                        if (keyStr.contains(ipValue) || valStr.contains(ipValue) || keyStr.matches(".*" + ipPattern + ".*") || valStr.matches(".*" + ipPattern + ".*")) {
                            return true;
                        }
                    }
                }
            }
        } catch (IllegalAccessException e) {
            System.err.println("[SECURITY] Ошибка рефлексии: " + e.getMessage());
        }
        return false;
    }

    public static void main(String[] args) {
        launch(args);
    }
}