package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.geometry.ResolvedBounds;
import com.cpz.utils.color.Colors;
import processing.core.PApplet;
import processing.core.PFont;

import java.util.List;

import static com.cpz.sim.datacenter.ui.util.Constants.*;

/** Operation's aisle temperature history and last-tick airflow. */
final class SelectedAisleStrip {
    static final int FRAME_COLOR = 0xff55748e;
    private static final String NO_AIRFLOW = "-- / -- m³/s";
    // Chart edges within the strip, at the same insets as the CLASSIC frame.
    private static final float CHART_LEFT = .175f;
    private static final float CHART_RIGHT = .813f;

    private final PApplet sketch;
    private final PFont font;
    private final RuntimeSession session;
    private List<TrendData.AisleSample> samples = List.of();
    private String airflow = NO_AIRFLOW;

    SelectedAisleStrip(PApplet sketch, PFont font, RuntimeSession session) {
        this.sketch = sketch;
        this.font = font;
        this.session = session;
    }

    void refresh(String aisle, RuntimeMetrics.AisleCooling cooling, ResolvedBounds strip) {
        airflow = cooling.group()
                .map(group -> session.formatAirflow(group.supplyAirflowCubicMetersPerSecond(),
                        group.exhaustAirflowCubicMetersPerSecond()))
                .orElse(NO_AIRFLOW);
        int chartWidth = Math.max(0, (int) (strip.width() * (CHART_RIGHT - CHART_LEFT)));
        samples = aisle == null || chartWidth < 2 ? List.of()
                : TrendData.aisle(session.recentHistory(chartWidth), aisle);
    }

    void draw(ResolvedBounds strip) {
        float left = strip.x() + strip.width() * CHART_LEFT;
        float right = strip.x() + strip.width() * CHART_RIGHT;
        float top = strip.y() + strip.height() * .102f;
        float bottom = strip.y() + strip.height() * .748f;
        float center = (left + right) / 2;
        sketch.pushStyle();
        sketch.stroke(FRAME_COLOR);
        sketch.strokeWeight(strip.height() * .004f);
        sketch.noFill();
        sketch.rectMode(PApplet.CORNERS);
        sketch.rect(left, top, right, bottom);
        float separator = strip.y() + strip.height() * .804f;
        sketch.line(left, separator, right, separator);
        drawHistory(left, top, bottom, strip.height());
        sketch.textFont(font);
        sketch.textAlign(PApplet.CENTER, PApplet.CENTER);
        float labelWidth = strip.width() * .80f;
        float labelSize = strip.height() * .027f;
        drawLabel("AVG SERVER TEMP", center, strip.y() + strip.height() * .04f, labelWidth, labelSize,
                COLOR_WHITE_LABEL);
        drawLabel("AIRFLOW", center, strip.y() + strip.height() * .872f, labelWidth, labelSize,
                COLOR_WHITE_LABEL);
        drawLabel(airflow, center, strip.y() + strip.height() * .919f, labelWidth, labelSize,
                COLOR_BLUE_LABEL);
        sketch.popStyle();
    }

    private void drawHistory(float left, float top, float bottom, float height) {
        var range = session.range();
        float min = range.minServerTemperatureCelsius();
        float max = range.maxServerTemperatureCelsius();
        sketch.strokeWeight(height * .005f);
        // CLASSIC draws one pixel per sample and starts with an empty frame until there is a segment.
        for (int i = 1; i < samples.size(); i++) {
            double previous = samples.get(i - 1).averageTemperature();
            double current = samples.get(i).averageTemperature();
            if (!Double.isFinite(previous) || !Double.isFinite(current)) continue;
            float from = max > min ? Math.clamp((float) ((previous - min) / (max - min)), 0, 1) : 0;
            float to = max > min ? Math.clamp((float) ((current - min) / (max - min)), 0, 1) : 0;
            sketch.stroke(Colors.lerpColor(COLOR_MIN_TEMPERATURE, COLOR_MAX_TEMPERATURE, to));
            sketch.line(left + i - 1, PApplet.lerp(bottom, top, from),
                    left + i, PApplet.lerp(bottom, top, to));
        }
    }

    private void drawLabel(String text, float x, float y, float maxWidth, float size, int color) {
        sketch.fill(color);
        sketch.textSize(size);
        float width = sketch.textWidth(text);
        if (width > maxWidth) sketch.textSize(size * maxWidth / width);
        sketch.text(text, x, y);
    }
}
