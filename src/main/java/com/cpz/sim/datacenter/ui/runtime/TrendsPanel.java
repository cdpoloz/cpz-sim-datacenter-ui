package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.geometry.ControlMeasure;
import com.cpz.processing.controls.controls.label.Label;
import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.sim.datacenter.ui.ui.MetricPresentation;
import com.cpz.sim.datacenter.ui.ui.render.TemperatureGraphRange;
import processing.core.PApplet;
import processing.core.PFont;
import processing.core.PImage;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.ToDoubleFunction;

import static com.cpz.sim.datacenter.ui.main.Launcher.PROPS;
import static com.cpz.sim.datacenter.ui.util.Constants.*;

/** The CLASSIC temperature and power charts over RUNTIME's recorded tick history. */
final class TrendsPanel {
    static final Set<String> LABEL_CODES = Set.of("lblTrends", "lblTrendsMaximumTemperatureServer",
            "lblTrendsRoomTemperature", "lblTrendsAirTemperature", "lblTrendsItLoad", "lblTrendsTotalLoad",
            "lblTrendsRoomTemperature01", "lblTrendsRoomTemperature02",
            "lblTrendsRoomTemperature03", "lblTrendsRoomTemperature04");

    private final PApplet sketch;
    private final PFont font;
    private final RuntimeSession session;
    private final PImage axes;
    private final Map<String, Label> labels = new LinkedHashMap<>();
    private final Map<Label, Float> labelSizes = new LinkedHashMap<>();
    private Plot temperaturePlot;
    private Plot powerPlot;
    private List<TrendData.Sample> history = List.of();
    private RackLocation rack;
    private long tick = Long.MIN_VALUE;
    private int width;
    private int height;
    private double powerCeilingWatts;

    record Plot(float left, float top, float bottom, int count) {
        static Plot load(String key, int width, int height) {
            float minX = coordinate(key, "min.x");
            return new Plot(minX * width, coordinate(key, "min.y") * height, coordinate(key, "max.y") * height,
                    Math.max(1, (int) ((coordinate(key, "max.x") - minX) * width)));
        }

        private static float coordinate(String key, String axis) {
            return Float.parseFloat(PROPS.getProperty(key + "." + axis));
        }

        float y(double value, double min, double max) {
            return Math.clamp(PApplet.map((float) value, (float) min, (float) max, bottom, top), top, bottom);
        }
    }

    TrendsPanel(PApplet sketch, PFont font, RuntimeSession session, Map<String, Label> sharedLabels, PImage overlay) {
        this.sketch = sketch;
        this.font = font;
        this.session = session;
        axes = overlay.get(RuntimeLayout.TRENDS_LEFT, RuntimeLayout.LOWER_TOP,
                RuntimeLayout.TRENDS_RIGHT - RuntimeLayout.TRENDS_LEFT, RuntimeLayout.LOWER_BOTTOM - RuntimeLayout.LOWER_TOP);
        sharedLabels.forEach((code, label) -> {
            if (LABEL_CODES.contains(code)) {
                labels.put(code, label);
                labelSizes.put(label, label.getStyleConfig().textSize / sketch.height);
            }
        });
    }

    void draw(RuntimeLayout layout, RackLocation selectedRack, TemperatureGraphRange range) {
        sketch.pushStyle();
        sketch.textFont(font);
        refresh(selectedRack);
        for (int i = 1; i <= 4; i++) {
            labels.get("lblTrendsRoomTemperature0" + i).setText(String.format(Locale.ROOT, "%.0f°C", range.tick(i)));
        }
        labels.values().forEach(Label::draw);
        sketch.strokeWeight(Float.parseFloat(PROPS.getProperty("ui.global.overview.graph.stroke.weigth")) * height);
        drawSeries(sketch, history, temperaturePlot, TrendData.Sample::server, range.minimum(), range.maximum(), COLOR_MAX_TEMPERATURE);
        drawSeries(sketch, history, temperaturePlot, TrendData.Sample::average, range.minimum(), range.maximum(), COLOR_MIN_TEMPERATURE);
        drawSeries(sketch, history, temperaturePlot, TrendData.Sample::air, range.minimum(), range.maximum(), COLOR_GREEN_LABEL);
        double maximum = powerCeilingWatts > 0 ? powerCeilingWatts : 1;
        drawSeries(sketch, history, powerPlot, TrendData.Sample::itWatts, 0, maximum, COLOR_BLUE_LABEL);
        drawSeries(sketch, history, powerPlot, TrendData.Sample::facilityWatts, 0, maximum, COLOR_YELLOW_LABEL);
        var bounds = layout.resolve(RuntimeLayout.Area.TRENDS, width, height);
        sketch.imageMode(PApplet.CORNER);
        sketch.noTint();
        sketch.image(axes, bounds.x(), bounds.y(), bounds.width(), bounds.height());
        sketch.popStyle();
    }

    private void refresh(RackLocation selectedRack) {
        boolean resized = width != sketch.width || height != sketch.height;
        if (resized) {
            width = sketch.width;
            height = sketch.height;
            temperaturePlot = Plot.load("ui.hottest.server.temperature", width, height);
            powerPlot = Plot.load("ui.it.total.load", width, height);
        }
        var step = session.snapshot();
        if (!resized && tick == step.tickIndex() && Objects.equals(rack, selectedRack)) return;
        tick = step.tickIndex();
        rack = selectedRack;
        var server = TrendData.hottestServer(step, rack);
        history = TrendData.project(session.recentHistory(Math.max(temperaturePlot.count(), powerPlot.count())), server);
        // CLASSIC's display ceiling uses installed IT power and rated room cooling power.
        powerCeilingWatts = step.operationalSnapshot().maxItPowerWatts()
                + step.coolingSnapshot().map(cooling -> cooling.ratedElectricalPowerWatts()).orElse(0.0);
        var current = TrendData.sample(step, server);
        String serverCode = rack == null ? "--" : rack.column() + "-" + rack.rackCode().value() + "---";
        if (server != null) serverCode = server.code();
        var formats = session.overviewFormats();
        setLegend("lblTrendsMaximumTemperatureServer", serverCode + ":" + MetricPresentation.temperature(current.server(), formats.temperature()), .553f);
        setLegend("lblTrendsRoomTemperature", "AVG SERVER:" + MetricPresentation.temperature(current.average(), formats.temperature()), .632f);
        setLegend("lblTrendsAirTemperature", "AIR TEMP:" + MetricPresentation.temperature(current.air(), formats.temperature()), .632f);
        setLegend("lblTrendsItLoad", "IT LOAD:" + MetricPresentation.trendsPower(current.itWatts()), .714f);
        setLegend("lblTrendsTotalLoad", "TOTAL LOAD:" + MetricPresentation.trendsPower(current.facilityWatts()), .793f);
    }

    private void setLegend(String code, String text, float right) {
        Label label = labels.get(code);
        label.setText(text);
        float size = height * labelSizes.get(label);
        sketch.textSize(size);
        // End the legend before its neighbour's baked colour swatch or the panel edge.
        float available = right * width - label.getTooltipBounds().x();
        float scale = Math.min(1, available / sketch.textWidth(text));
        label.setTextSize(ControlMeasure.relative(size * scale / height));
    }

    static void drawSeries(PApplet sketch, List<TrendData.Sample> samples, Plot plot,
                           ToDoubleFunction<TrendData.Sample> metric, double min, double max, int color) {
        if (samples.size() < 2) return;
        long firstTick = Math.max(samples.getFirst().tick(), samples.getLast().tick() - plot.count() + 1);
        sketch.stroke(color);
        double previous = Double.NaN;
        long previousTick = firstTick;
        for (var sample : samples) {
            if (sample.tick() < firstTick) continue;
            double current = metric.applyAsDouble(sample);
            if (sample.tick() - previousTick == 1 && Double.isFinite(previous) && Double.isFinite(current)) {
                float x = plot.left() + (sample.tick() - firstTick);
                sketch.line(x, plot.y(current, min, max), x - 1, plot.y(previous, min, max));
            }
            previous = current;
            previousTick = sample.tick();
        }
    }
}
