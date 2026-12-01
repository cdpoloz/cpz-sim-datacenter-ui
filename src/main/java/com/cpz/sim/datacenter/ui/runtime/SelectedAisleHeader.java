package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.geometry.ControlBounds;
import com.cpz.processing.controls.controls.geometry.ResolvedBounds;
import com.cpz.sim.datacenter.snapshot.ServerGroupOperationalSnapshot;
import com.cpz.utils.color.Colors;
import processing.core.PApplet;
import processing.core.PFont;
import processing.core.PImage;

import java.util.Arrays;

import static com.cpz.sim.datacenter.ui.util.Constants.*;

/** CLASSIC panel artwork with operational or cooling data from the runtime snapshot. */
final class SelectedAisleHeader {
    // Positions refer to the 3840 × 1986 CLASSIC PNG before cropping.
    private static final int LEFT = 1722, TOP = 154, RIGHT = 2671, BOTTOM = 1249;
    private static final int METRICS_BOTTOM = 358;
    private static final int BADGE_CENTER = 2566;

    private final PApplet sketch;
    private final PFont font;
    private final PImage operationArtwork, coolingArtwork;
    private AisleMetrics metrics;
    private int averageColor, maximumColor;

    SelectedAisleHeader(PApplet sketch, PFont font) {
        this.sketch = sketch;
        this.font = font;
        var source = sketch.loadImage("data/img/ui_backgroundSelectedAisle.png");
        operationArtwork = source.get(LEFT, TOP, RIGHT - LEFT, BOTTOM - TOP);
        // Clear the perspective, side profile and thermal footer inside the CLASSIC frame.
        clear(operationArtwork, 1748, METRICS_BOTTOM, 2646, 1218);
        clear(operationArtwork, 2040, 1218, 2350, 1234);
        coolingArtwork = operationArtwork.get();
        // Cooling uses the full row width for the grouped airflow text.
        clear(coolingArtwork, 2039, 260, 2349, 334);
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

    static ControlBounds navigationBounds(ResolvedBounds panel, int index, int width, int height) {
        return buttonBounds(panel, 2413 + 45 * index, 38, width, height);
    }

    static ControlBounds modeBounds(ResolvedBounds panel, int width, int height) {
        return buttonBounds(panel, 2319, 128, width, height);
    }

    private static ControlBounds buttonBounds(ResolvedBounds panel, int center, int buttonWidth, int width, int height) {
        return ControlBounds.relative(x(panel, center) / width, y(panel, 195) / height,
                panel.width() * buttonWidth / (RIGHT - LEFT) / height,
                panel.height() * 38 / (BOTTOM - TOP) / height);
    }

    void refresh(ServerGroupOperationalSnapshot group, RuntimeSession session) {
        metrics = AisleMetrics.from(group, session::formatTemperature);
        averageColor = temperatureColor(group == null ? Double.NaN : group.averageOnlineTemperatureCelsius(), session);
        maximumColor = temperatureColor(group == null ? Double.NaN : group.maximumTemperatureCelsius(), session);
    }

    private static int temperatureColor(double temperature, RuntimeSession session) {
        if (!Double.isFinite(temperature)) return COLOR_WHITE_LABEL;
        var range = session.range();
        float min = range.minServerTemperatureCelsius(), max = range.maxServerTemperatureCelsius();
        return Colors.lerpColor(COLOR_MIN_TEMPERATURE, COLOR_MAX_TEMPERATURE,
                max > min ? Math.clamp((float) ((temperature - min) / (max - min)), 0, 1) : 0);
    }

    AisleMetrics metrics() {
        return metrics;
    }

    void draw(ResolvedBounds panel, String columns, String selectionStatus, String coolingText) {
        sketch.pushStyle();
        sketch.imageMode(PApplet.CORNER);
        sketch.noTint();
        sketch.image(coolingText == null ? operationArtwork : coolingArtwork,
                panel.x(), panel.y(), panel.width(), panel.height());
        sketch.textFont(font);
        sketch.textAlign(PApplet.LEFT, PApplet.CENTER);
        text(panel, "SELECTED AISLE", 1798, 195, 28, 455, COLOR_WHITE_LABEL);
        sketch.textAlign(PApplet.CENTER, PApplet.CENTER);
        text(panel, columns, BADGE_CENTER, 195, 26, 132, COLOR_BLUE_LABEL);
        if (coolingText != null) {
            int lineY = 262;
            for (String line : coolingText.split("\n")) {
                text(panel, line, 2196, lineY, 24, 850, COLOR_WHITE_LABEL);
                lineY += 34;
            }
        } else {
            drawMetric(panel, "AVG SERVER TEMP", metrics.average(), 1899, averageColor);
            drawMetric(panel, "MAX SERVER TEMP", metrics.maximum(), 2196, maximumColor);
            drawMetric(panel, "IT LOAD", metrics.load(), 2493, COLOR_BLUE_LABEL);
            text(panel, selectionStatus.isEmpty() ? metrics.status() : selectionStatus,
                    1899, 334, 19, 278, COLOR_WHITE_LABEL);
            text(panel, metrics.locationText(), 2196, 334, 19, 278, COLOR_WHITE_LABEL);
        }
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
