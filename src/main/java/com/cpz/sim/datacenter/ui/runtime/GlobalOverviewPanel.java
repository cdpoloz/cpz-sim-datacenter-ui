package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.geometry.ControlBounds;
import com.cpz.processing.controls.controls.geometry.ControlMeasure;
import com.cpz.processing.controls.controls.indicator.Indicator;
import com.cpz.processing.controls.controls.indicator.IndicatorFactory;
import com.cpz.processing.controls.controls.indicator.config.IndicatorConfigLoader;
import com.cpz.processing.controls.controls.label.Label;
import com.cpz.processing.controls.core.util.JsonConfigSupport;
import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.sim.datacenter.ui.ui.panel.GlobalOverviewPresentation;
import com.cpz.sim.datacenter.ui.ui.render.OverviewCardGraphs;
import com.cpz.sim.datacenter.ui.ui.render.TemperatureGraphRange;
import processing.core.PApplet;
import processing.core.PFont;
import processing.core.PImage;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Draws the CLASSIC controls and foreground glow over the shared lower-row background. */
final class GlobalOverviewPanel {
    private static final Set<String> LABEL_CODES = Set.of("lblGlobalOverview",
            "lblAverageServerTemperature", "lblAverageServerTemperatureValue",
            "lblRoomMaximumRackTemperature", "lblRoomMaximumRackTemperatureValue",
            "lblRoomMaximumRackTemperatureLocation", "lblRoomItLoad", "lblRoomItLoadValue",
            "lblRoomHvacLoad", "lblRoomHvacLoadValue", "lblRoomTotalElectricalLoad",
            "lblRoomTotalElectricalLoadValue", "lblRoomCoolingMode", "lblRoomCoolingModeValue",
            "lblRoomPue", "lblRoomPueValue", "lblSystemStatus", "lblSystemStatusValue");
    private static final Set<String> INDICATOR_CODES = Set.of("indCoolingMode",
            "indRoomPueBar1", "indRoomPueBar2", "indRoomPueBar3", "indRoomPueBar4", "indRoomPueBar5", "indRoomPueBar6",
            "indSystemStatus", "indSystemStatusNormal", "indSystemStatusWatch",
            "indSystemStatusWarning", "indSystemStatusCritical");

    private final PApplet sketch;
    private final PFont font;
    private final RuntimeSession session;
    private final PImage glow;
    private final OverviewCardGraphs graphs;
    private RackLocation selectedRack;
    private boolean graphRangeDirty;
    private final Map<String, Label> labels;
    private final Map<String, Indicator> indicators = new LinkedHashMap<>();
    private final Map<Label, Float> labelSizes = new LinkedHashMap<>();
    private final Map<Indicator, ControlBounds> indicatorBounds = new LinkedHashMap<>();

    GlobalOverviewPanel(PApplet sketch, PFont font, RuntimeSession session, Map<String, Label> sharedLabels, PImage overlay) {
        this.sketch = sketch;
        this.font = font;
        this.session = session;
        graphs = new OverviewCardGraphs(sketch, session::recentHistory);
        glow = overlay.get(RuntimeLayout.OVERVIEW_LEFT, RuntimeLayout.LOWER_TOP,
                RuntimeLayout.OVERVIEW_RIGHT - RuntimeLayout.OVERVIEW_LEFT,
                RuntimeLayout.LOWER_BOTTOM - RuntimeLayout.LOWER_TOP);
        labels = new LinkedHashMap<>();
        sharedLabels.forEach((code, label) -> {
            if (LABEL_CODES.contains(code)) {
                labels.put(code, label);
                labelSizes.put(label, label.getStyleConfig().textSize / sketch.height);
            }
        });

        String path = "data/config/indicators.json";
        var entries = JsonConfigSupport.getRequiredArray(JsonConfigSupport.loadRequiredObject(sketch, path,
                "Global Overview indicators"), "controls", path);
        var loader = new IndicatorConfigLoader(sketch);
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.getJSONObject(i);
            String code = entry.getString("code", "");
            if (!INDICATOR_CODES.contains(code)) continue;
            var config = loader.loadFromJson(entry, path);
            var indicator = IndicatorFactory.create(sketch, config);
            indicators.put(code, indicator);
            indicatorBounds.put(indicator, config.getBounds());
        }

        // Runtime equipment is controlled by operator switches, with no automatic mode selector.
        // Equipment remains under manual control when the operator switches it off.
        boolean manual = !session.coolingUnits().isEmpty() || session.rackCoolingAvailable();
        indicators.get("indCoolingMode").setOn(manual);
        if (!manual) labels.get("lblRoomCoolingModeValue").setText("--");
        resize();
        refresh();
    }

    static Set<String> labelCodes() { return LABEL_CODES; }

    void resize() {
        float scale = RuntimeLayout.lowerControlScale(sketch.width, sketch.height);
        labelSizes.forEach((label, size) -> label.setTextSize(ControlMeasure.relative(size * scale)));
        indicatorBounds.forEach((indicator, bounds) -> indicator.setBounds(ControlBounds.relative(
                bounds.x().value(), bounds.y().value(), bounds.width().value() * scale, bounds.height().value() * scale)));
    }

    void refresh() {
        var step = session.snapshot();
        var values = GlobalOverviewPresentation.project(step.operationalSnapshot(), step.healthSnapshot(),
                session.definition().alertPolicy(), session.overviewFormats());
        GlobalOverviewPresentation.apply(values, labels, indicators);
    }

    void invalidateGraphRange(RackLocation selectedRack) {
        this.selectedRack = selectedRack;
        graphRangeDirty = true;
    }

    TemperatureGraphRange temperatureRange() { return graphs.temperatureRange(); }

    void draw(RuntimeLayout layout) {
        sketch.pushStyle();
        sketch.textFont(font);
        labels.values().forEach(Label::draw);
        indicators.values().forEach(Indicator::draw);
        if (graphRangeDirty) {
            graphs.updateTemperatureRange(selectedRack, session.range().maxServerTemperatureCelsius());
            graphRangeDirty = false;
        }
        graphs.draw();
        var bounds = layout.resolve(RuntimeLayout.Area.SUMMARY, sketch.width, sketch.height);
        sketch.imageMode(PApplet.CORNER);
        sketch.noTint();
        sketch.image(glow, bounds.x(), bounds.y(), bounds.width(), bounds.height());
        sketch.popStyle();
    }
}
