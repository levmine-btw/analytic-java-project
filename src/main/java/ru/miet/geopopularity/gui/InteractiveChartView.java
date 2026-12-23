package ru.miet.geopopularity.gui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

import javafx.scene.Cursor;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.Pane;

/**
 * Интерактивный график с зумом и панорамированием.
 * При зуме график перерисовывается с новыми диапазонами данных.
 */
public class InteractiveChartView extends Pane {

    private final ImageView imageView;
    
    // Исходные данные
    private List<Double> xData;
    private List<List<Double>> ySeries;
    private List<String> seriesNames;
    private BiFunction<Double, Double, Image> chartGenerator;
    
    // Параметры зума
    private double xMin, xMax;
    private double originalXMin, originalXMax;
    private double scale = 1.0;
    
    // Параметры панорамирования
    private double anchorX;
    private boolean isDragging = false;

    public InteractiveChartView() {
        imageView = new ImageView();
        imageView.setSmooth(true);
        imageView.fitWidthProperty().bind(widthProperty());
        imageView.setPreserveRatio(true);
        setMinWidth(0);
        this.getChildren().add(imageView);
        setupEventHandlers();
    }

    /**
     * Инициализирует график с данными и функцией генерации.
     */
    public void initialize(List<Double> xData, List<List<Double>> ySeries, 
                          List<String> seriesNames,
                          BiFunction<Double, Double, Image> chartGenerator) {
        this.xData = new ArrayList<>(xData);
        this.ySeries = new ArrayList<>();
        for (List<Double> series : ySeries) {
            this.ySeries.add(new ArrayList<>(series));
        }
        this.seriesNames = new ArrayList<>(seriesNames);
        this.chartGenerator = chartGenerator;
        
        if (!xData.isEmpty()) {
            this.originalXMin = xData.get(0);
            this.originalXMax = xData.get(xData.size() - 1);
            this.xMin = originalXMin;
            this.xMax = originalXMax;
        }
        
        redrawChart();
    }

    /**
     * Перерисовывает график с текущим диапазоном.
     */
    private void redrawChart() {
        if (chartGenerator == null || xData.isEmpty()) return;
        
        Image chartImage = chartGenerator.apply(xMin, xMax);
        if (chartImage != null) {
            imageView.setImage(chartImage);
            prefHeightProperty().bind(widthProperty().multiply(chartImage.getHeight() / chartImage.getWidth()));
        }
    }

    /**
     * Сбрасывает зум к исходному диапазону.
     */
    public void resetZoom() {
        xMin = originalXMin;
        xMax = originalXMax;
        scale = 1.0;
        redrawChart();
    }

    // === Обработчики событий ===
    private void setupEventHandlers() {
        this.setOnScroll(this::handleScroll);
        this.setOnMousePressed(this::handleMousePressed);
        this.setOnMouseDragged(this::handleMouseDragged);
        this.setOnMouseReleased(this::handleMouseReleased);
        this.setOnMouseExited(this::handleMouseExited);
        this.setOnMouseClicked(event -> {
            if (event.getClickCount() == 2) {
                resetZoom();
            }
        });
    }

    private void handleScroll(ScrollEvent event) {
        event.consume();
        
        double delta = event.getDeltaY();
        if (delta == 0) return;
        
        // Вычисляем позицию курсора относительно графика (0.0 - 1.0)
        double mouseRatio = event.getX() / getWidth();
        if (mouseRatio < 0) mouseRatio = 0;
        if (mouseRatio > 1) mouseRatio = 1;
        
        // Текущий диапазон
        double currentRange = xMax - xMin;
        double zoomFactor = delta > 0 ? 0.8 : 1.25; // Зум in/out
        
        // Новый диапазон
        double newRange = currentRange * zoomFactor;
        
        // Ограничения
        double maxRange = originalXMax - originalXMin;
        if (newRange > maxRange) newRange = maxRange;
        if (newRange < 10) newRange = 10; // Минимальный диапазон
        
        // Вычисляем новую точку фокуса
        double focusPoint = xMin + mouseRatio * currentRange;
        double newMin = focusPoint - mouseRatio * newRange;
        double newMax = focusPoint + (1 - mouseRatio) * newRange;
        
        // Ограничиваем границами данных
        if (newMin < originalXMin) {
            newMin = originalXMin;
            newMax = newMin + newRange;
        }
        if (newMax > originalXMax) {
            newMax = originalXMax;
            newMin = newMax - newRange;
        }
        
        xMin = newMin;
        xMax = newMax;
        scale = maxRange / newRange;
        
        redrawChart();
    }

    private void handleMousePressed(MouseEvent event) {
        if (event.isPrimaryButtonDown()) {
            isDragging = true;
            anchorX = event.getX();
            this.setCursor(Cursor.CLOSED_HAND);
            event.consume();
        }
    }

    private void handleMouseDragged(MouseEvent event) {
        if (isDragging) {
            double dx = event.getX() - anchorX;
            anchorX = event.getX();
            
            // Переводим смещение пикселей в данные
            double currentRange = xMax - xMin;
            double dataShift = -(dx / getWidth()) * currentRange;
            
            xMin += dataShift;
            xMax += dataShift;
            
            // Ограничиваем границами
            if (xMin < originalXMin) {
                double offset = originalXMin - xMin;
                xMin = originalXMin;
                xMax += offset;
            }
            if (xMax > originalXMax) {
                double offset = xMax - originalXMax;
                xMax = originalXMax;
                xMin -= offset;
            }
            
            redrawChart();
            event.consume();
        }
    }

    private void handleMouseReleased(MouseEvent event) {
        isDragging = false;
        this.setCursor(Cursor.DEFAULT);
    }

    private void handleMouseExited(MouseEvent event) {
        isDragging = false;
        this.setCursor(Cursor.DEFAULT);
    }

    // === Геттеры для диапазонов ===
    public double getXMin() { return xMin; }
    public double getXMax() { return xMax; }
}