package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.geometry.ControlBounds;
import com.cpz.processing.controls.controls.geometry.ControlMeasure;
import com.cpz.processing.controls.controls.geometry.ResolvedBounds;
import com.cpz.processing.controls.controls.label.Label;
import com.cpz.sim.datacenter.snapshot.CoolingZoneGroupSnapshot;
import processing.core.PApplet;
import processing.core.PFont;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Operation's cooling metrics, rendered with the shared CLASSIC labels. */
final class SelectedAisleFooter {
    private static final String COVERAGE = "lblSelectedAisleThermalCoverage";
    private static final String DELTA = "lblSelectedAisleTemperatureDelta";
    private static final String RECIRCULATION = "lblSelectedAisleRecirculation";
    private static final String VALUE = "Value";
    static final Set<String> LABEL_CODES = Set.of(COVERAGE, COVERAGE + VALUE, DELTA, DELTA + VALUE,
            RECIRCULATION, RECIRCULATION + VALUE);

    private record Metric(Label heading, Label value, float headingSize, float valueSize) {
        Metric(Map<String, Label> labels, String code, float height) {
            this(labels.get(code), labels.get(code + VALUE),
                    labels.get(code).getStyleConfig().textSize / height,
                    labels.get(code + VALUE).getStyleConfig().textSize / height);
        }
    }

    private final PApplet sketch;
    private final PFont font;
    private final RuntimeSession session;
    private final Metric coverage, delta, recirculation;
    private final List<Metric> metrics;

    SelectedAisleFooter(PApplet sketch, PFont font, RuntimeSession session, Map<String, Label> labels) {
        this.sketch = sketch;
        this.font = font;
        this.session = session;
        coverage = new Metric(labels, COVERAGE, sketch.height);
        delta = new Metric(labels, DELTA, sketch.height);
        recirculation = new Metric(labels, RECIRCULATION, sketch.height);
        metrics = List.of(coverage, delta, recirculation);
    }

    void layout(ResolvedBounds footer, int height) {
        float blockWidth = footer.width() / metrics.size();
        // Keep the configured type size at the reference aspect and fit long headings on narrower canvases.
        float textScale = Math.min(1, blockWidth / (height * .115f));
        for (int i = 0; i < metrics.size(); i++) {
            var metric = metrics.get(i);
            float left = footer.x() + i * blockWidth;
            metric.heading().setBounds(ControlBounds.absolute(left, footer.y() + footer.height() * .22f,
                    blockWidth, footer.height() * .36f));
            metric.value().setBounds(ControlBounds.absolute(left, footer.y() + footer.height() * .58f,
                    blockWidth, footer.height() * .42f));
            metric.heading().setTextSize(ControlMeasure.relative(metric.headingSize() * textScale));
            metric.value().setTextSize(ControlMeasure.relative(metric.valueSize() * textScale));
        }
    }

    void refresh(Optional<CoolingZoneGroupSnapshot> group) {
        coverage.value().setText(group.map(g -> session.formatPercentage(g.thermalCoverage())).orElse("--"));
        delta.value().setText(group.map(g -> session.formatTemperature(g.airTemperatureRiseCelsius())).orElse("--"));
        recirculation.value().setText(group.map(g -> session.formatPercentage(g.averageRecirculationFraction())).orElse("--"));
    }

    void draw(RuntimeLayout.AisleOperation operation) {
        var footer = operation.footer();
        var strip = operation.strip();
        float top = footer.y();
        sketch.pushStyle();
        sketch.stroke(SelectedAisleStrip.FRAME_COLOR);
        sketch.strokeWeight(strip.height() * .004f);
        sketch.line(strip.x(), strip.y(), strip.x(), top);
        sketch.line(footer.x(), top, footer.x() + footer.width(), top);
        sketch.strokeWeight(strip.height() * .003f);
        for (int i = 1; i < metrics.size(); i++) {
            float x = footer.x() + i * footer.width() / metrics.size();
            sketch.line(x, top + footer.height() * .13f, x, top + footer.height() * .85f);
        }
        sketch.textFont(font);
        for (var metric : metrics) {
            metric.heading().draw();
            metric.value().draw();
        }
        sketch.popStyle();
    }
}
