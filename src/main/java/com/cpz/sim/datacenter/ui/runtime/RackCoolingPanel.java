package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.toggle.Toggle;
import com.cpz.processing.controls.controls.toggle.ToggleFactory;
import com.cpz.processing.controls.controls.toggle.config.ToggleConfigLoader;
import com.cpz.processing.controls.core.input.PointerEvent;
import com.cpz.processing.controls.core.overlay.tooltip.util.TooltipOverlayController;
import com.cpz.processing.controls.core.util.JsonConfigSupport;
import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.sim.datacenter.ui.controls.RackCoolingTooltip;
import processing.core.PApplet;
import processing.data.JSONObject;

import java.util.Objects;
import java.util.stream.IntStream;

/** Integrated cooling switch for the currently displayed rack. */
final class RackCoolingPanel {
    private static final String CONFIG = "data/config/toggles.json";
    private static final String COOLING_CONTROL = "tglSelectedRackCooling";

    private final PApplet sketch;
    private final RuntimeSession session;
    private final RoomMap room;
    private final TooltipOverlayController tooltips;
    private final Toggle snowflake;
    private RackLocation displayedRack;
    private boolean syncing;

    RackCoolingPanel(PApplet sketch, RuntimeSession session, RoomMap room, TooltipOverlayController tooltips) {
        this.sketch = sketch;
        this.session = session;
        this.room = room;
        this.tooltips = tooltips;
        var config = JsonConfigSupport.loadRequiredObject(sketch, CONFIG, "rack cooling switch");
        var controls = JsonConfigSupport.getRequiredArray(config, "controls", CONFIG);
        var loader = new ToggleConfigLoader(sketch);
        JSONObject entry = IntStream.range(0, controls.size()).mapToObj(controls::getJSONObject)
                .filter(control -> COOLING_CONTROL.equals(control.getString("code", "")))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Missing " + COOLING_CONTROL + " in " + CONFIG));
        // The frame shares the original canvas anchors, so keep the configured snowflake bounds.
        snowflake = ToggleFactory.create(sketch, loader.loadFromJson(entry, CONFIG));
        if (snowflake.getTooltip() == null) snowflake.setTooltip("");
        tooltips.registerTarget(snowflake);
        snowflake.setChangeListener(state -> {
            if (!syncing) {
                session.setRackCooling(displayedRack, state == 1);
                refresh();
            }
        });
        refresh();
    }

    void refresh() {
        var selected = room.selected();
        if (!Objects.equals(selected, displayedRack)) {
            cancelPointer();
            displayedRack = selected;
        }
        var cooling = session.rackCooling(displayedRack);
        snowflake.setVisible(cooling.isPresent());
        snowflake.setEnabled(cooling.isPresent());
        snowflake.getTooltip().setEnabled(cooling.isPresent());
        syncing = true;
        try {
            snowflake.setState(cooling.filter(RuntimeSession.RackCooling::enabled).isPresent() ? 1 : 0);
        } finally {
            syncing = false;
        }
        snowflake.setTooltipText(cooling.map(unit -> RackCoolingTooltip.text(unit.definition(), unit.enabled(),
                unit.electricalWatts(), unit.lastTick())).orElse(""));
        resize();
    }

    void resize() {
        RackCoolingTooltip.resize(snowflake.getTooltip(), sketch.height, session.rackCoolingTooltipTextSize());
        tooltips.refresh();
    }

    void cancelPointer() {
        snowflake.handlePointerEvent(new PointerEvent(PointerEvent.Type.RELEASE, -1, -1));
        tooltips.showIfMouseOver(-1, -1);
    }

    void pointer(PointerEvent event) { snowflake.handlePointerEvent(event); }

    void draw() { snowflake.draw(); }
}
