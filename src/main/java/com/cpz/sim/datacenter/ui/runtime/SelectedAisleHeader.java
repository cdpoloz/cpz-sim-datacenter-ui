package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.geometry.ResolvedBounds;
import com.cpz.sim.datacenter.snapshot.ServerGroupOperationalSnapshot;
import processing.core.PApplet;
import processing.core.PFont;
import processing.core.PImage;

import java.util.Arrays;

import static com.cpz.sim.datacenter.ui.util.Constants.*;

/** CLASSIC panel artwork with operational data from the runtime snapshot. */
final class SelectedAisleHeader {
    // Positions refer to the 3840 × 1986 CLASSIC PNG before cropping.
    private static final int LEFT = 1722, TOP = 154, RIGHT = 2671, BOTTOM = 1249;
    private static final int METRICS_BOTTOM = 358;
    private static final int BADGE_CENTER = 2566;

    private final PApplet sketch;
    private final PFont font;
    private final PImage artwork;
    private AisleMetrics metrics;
    private int averageColor, maximumColor;

    SelectedAisleHeader(PApplet sketch, PFont font) {
        this.sketch = sketch;
        this.font = font;
        var source = sketch.loadImage("data/img/ui_backgroundSelectedAisle.png");
        artwork = source.get(LEFT, TOP, RIGHT - LEFT, BOTTOM - TOP);
        // Clear the perspective, side profile and thermal footer inside the CLASSIC frame.
        clear(artwork, 1748, METRICS_BOTTOM, 2646, 1218);
        clear(artwork, 2040, 1218, 2350, 1234);
    }

    private static void clear(PImage artwork, int left, int top, int right, int bottom) {
        artwork.loadPixels();
        int fill = artwork.pixels[(250 - TOP) * artwork.width + 10];
        for (int y = top - TOP; y < bottom - TOP; y++) {
            int row = y * artwork.width - LEFT;
            Arrays.fill(artwork.pixels, row + left, row + right, fill);
        }
        artwork.updatePixels();
    }

    static float rackGridTop(float top, float height) {
        return top + height * (376 - TOP) / (BOTTOM - TOP);
    }

    void refresh(ServerGroupOperationalSnapshot group, RuntimeSession session) {
        metrics = AisleMetrics.from(group, session::formatTemperature);
        averageColor = temperatureColor(group == null ? Double.NaN : group.averageOnlineTemperatureCelsius(), session);
        maximumColor = temperatureColor(group == null ? Double.NaN : group.maximumTemperatureCelsius(), session);
    }

    private static int temperatureColor(double temperature, RuntimeSession session) {
        return Double.isFinite(temperature) ? RackDisplay.thermalColor(temperature, session.range()) : COLOR_WHITE_LABEL;
    }

    int maximumColor() {
        return maximumColor;
    }

    AisleMetrics metrics() {
        return metrics;
    }

    void draw(ResolvedBounds panel, String columns, String selectionStatus) {
        sketch.pushStyle();
        sketch.imageMode(PApplet.CORNER);
        sketch.noTint();
        sketch.image(artwork, panel.x(), panel.y(), panel.width(), panel.height());
        sketch.textFont(font);
        sketch.textAlign(PApplet.LEFT, PApplet.CENTER);
        text(panel, "SELECTED AISLE", 1798, 195, 28, 455, COLOR_WHITE_LABEL);
        sketch.textAlign(PApplet.CENTER, PApplet.CENTER);
        text(panel, columns, BADGE_CENTER, 195, 26, 132, COLOR_BLUE_LABEL);
        drawMetric(panel, "AVG SERVER TEMP", metrics.average(), 1899, averageColor);
        drawMetric(panel, "MAX SERVER TEMP", metrics.maximum(), 2196, maximumColor);
        drawMetric(panel, "IT LOAD", metrics.load(), 2493, COLOR_BLUE_LABEL);
        text(panel, selectionStatus.isEmpty() ? metrics.status() : selectionStatus,
                1899, 334, 19, 278, COLOR_WHITE_LABEL);
        text(panel, metrics.locationText(), 2196, 334, 19, 278, COLOR_WHITE_LABEL);
        sketch.popStyle();
    }

    private void drawMetric(ResolvedBounds panel, String label, String value, int center, int color) {
        text(panel, label, center, 268, 21, 278, COLOR_WHITE_LABEL);
        text(panel, value, center, 301, 42, 278, color);
    }

    private void text(ResolvedBounds panel, String text, int x, int y, int size, int maxWidth, int color) {
        if (text.isEmpty()) return;
        sketch.fill(color);
        float textSize = panel.height() * size / (BOTTOM - TOP);
        sketch.textSize(textSize);
        float width = sketch.textWidth(text);
        float available = panel.width() * maxWidth / (RIGHT - LEFT);
        if (width > available) sketch.textSize(textSize * available / width);
        sketch.text(text, x(panel, x), y(panel, y));
    }

    private static float x(ResolvedBounds panel, int x) {
        return panel.x() + panel.width() * (x - LEFT) / (RIGHT - LEFT);
    }

    private static float y(ResolvedBounds panel, int y) {
        return panel.y() + panel.height() * (y - TOP) / (BOTTOM - TOP);
    }
}
