package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.geometry.ControlBounds;
import com.cpz.processing.controls.controls.geometry.ResolvedBounds;
import com.cpz.processing.controls.controls.indicator.Indicator;
import com.cpz.processing.controls.controls.indicator.IndicatorFactory;
import com.cpz.processing.controls.controls.indicator.config.IndicatorConfigLoader;
import com.cpz.processing.controls.core.util.JsonConfigSupport;
import com.cpz.sim.datacenter.ui.ui.RackTablePresentation.Status;
import processing.core.PApplet;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;

/** CLASSIC table indicators anchored to the RUNTIME row bands. */
final class RackSlotIndicators {
    private static final String PATH = "data/config/indicators.json";
    private static final String AI_CODE = "indSlotAI01-2";
    private static final Map<String, Status> PRIMARY_CODES = Map.of(
            "indSlotEmpty01", Status.EMPTY,
            "indSlotOffline01", Status.OFFLINE,
            "indSlotOk01", Status.OK,
            "indSlotAlert01", Status.ALERT);

    private record Icon(Indicator control, ResolvedBounds design) {
        float centerX() { return design.x() + design.width() / 2 - RackPanel.ART_LEFT; }
        float centerY() { return design.y() + design.height() / 2; }

        void draw(float y, float referenceY, float scale) {
            float width = design.width() * scale;
            float height = design.height() * scale;
            control.setBounds(ControlBounds.absolute(centerX() - width / 2,
                    y + (centerY() - referenceY) * scale - height / 2, width, height));
            control.draw();
        }
    }

    private final Map<Status, Icon> primary = new EnumMap<>(Status.class);
    private final Icon check;
    private final Icon ai;

    RackSlotIndicators(PApplet sketch) {
        var root = JsonConfigSupport.loadRequiredObject(sketch, PATH, "rack slot indicators");
        var entries = JsonConfigSupport.getRequiredArray(root, "controls", PATH);
        var loader = new IndicatorConfigLoader(sketch);
        var icons = new HashMap<String, Icon>();
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.getJSONObject(i);
            String code = entry.getString("code", "");
            if (PRIMARY_CODES.containsKey(code) || AI_CODE.equals(code)) {
                var config = loader.loadFromJson(entry, PATH);
                var control = IndicatorFactory.create(sketch, config);
                control.setOn(true);
                icons.put(code, new Icon(control, config.getBounds().resolve(3840, 1986)));
            }
        }
        if (icons.size() != PRIMARY_CODES.size() + 1) {
            throw new IllegalArgumentException("Missing CLASSIC rack slot indicators in " + PATH);
        }
        PRIMARY_CODES.forEach((code, status) -> primary.put(status, icons.get(code)));
        check = primary.get(Status.OK);
        ai = icons.get(AI_CODE);
    }

    void draw(Status status, boolean aiServer, float y, float rowHeight) {
        // Keep the configured offsets and size at 12 slots. Shrink the icons for denser tables.
        float scale = Math.min(1, rowHeight * .85f / check.design().height());
        var icon = primary.get(status);
        if (icon != null) icon.draw(y, check.centerY(), scale);
        if (aiServer) ai.draw(y, check.centerY(), scale);
    }
}
