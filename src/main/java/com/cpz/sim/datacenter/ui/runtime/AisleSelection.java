package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.sim.datacenter.config.definition.HotAisleDefinition;
import com.cpz.sim.datacenter.model.RackLocation;

/** Selection and layout of declared aisles; column order follows the definition. */
final class AisleSelection {
    private final RoomMap room;
    private final SelectedAisleConfig config;
    private int index = -1;
    AisleSelection(RoomMap room) { this(room, SelectedAisleConfig.DEFAULT); }
    AisleSelection(RoomMap room, SelectedAisleConfig config) {
        this.room = room;
        this.config = config;
    }
    HotAisleDefinition selected() { return index < 0 ? null : room.hotAisles().get(index); }
    String columnName() {
        var aisle = selected();
        return aisle == null || aisle.columns().isEmpty() ? "--" : String.join("–", aisle.columns());
    }
    boolean canPrevious() { return index > 0; }
    boolean canNext() { return index + 1 < room.hotAisles().size(); }
    void selectRack(RackLocation location) {
        room.select(location);
        if (selected() != null && selected().columns().contains(location.column())) return;
        index = -1;
        for (int i = 0; i < room.hotAisles().size(); i++) {
            if (room.hotAisles().get(i).columns().contains(location.column())) { index = i; break; }
        }
    }
    AislePerspective perspective(RuntimeLayout layout, int width, int height) {
        var aisle = selected();
        if (aisle == null) return AislePerspective.EMPTY;
        var bounds = layout.aisleOperation(width, height).perspective();
        return AislePerspective.project(room, aisle.columns(), bounds, config.airflowArrowDirection(aisle.code()));
    }
    void change(int direction) {
        int next = index < 0 ? (direction > 0 ? 0 : -1) : index + direction;
        if (next < 0 || next >= room.hotAisles().size()) return;
        index = next;
        if (room.selected() != null && !selected().columns().contains(room.selected().column())) room.clearSelection();
    }
}
