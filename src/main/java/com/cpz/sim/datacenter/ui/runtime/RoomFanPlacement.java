package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.geometry.ControlBounds;
import com.cpz.processing.controls.controls.geometry.ResolvedBounds;
import com.cpz.sim.datacenter.config.definition.CoolingConfigDefinition;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class RoomFanPlacement {
    private static final float MIN_ICON_SIDE = 12;

    private RoomFanPlacement() { }

    static Map<String, List<RoomMap.Placement>> zoneRacks(CoolingConfigDefinition cooling, RoomMap.Geometry geometry) {
        var zoneRacks = new LinkedHashMap<String, List<RoomMap.Placement>>();
        for (var zone : cooling.zones()) {
            zoneRacks.put(zone.code(), geometry.racks().stream()
                    .filter(p -> zone.columns().contains(p.rack().location().column())
                            && zone.rackCodes().contains(p.rack().location().rackCode().value()))
                    .toList());
        }
        return zoneRacks;
    }

    static float outlineLeft(ResolvedBounds column) {
        return column.x() + (column.width() - RoomMap.columnOutlineWidth(column.width())) / 2;
    }

    static float outlineRight(ResolvedBounds column) {
        return column.x() + (column.width() + RoomMap.columnOutlineWidth(column.width())) / 2;
    }

    static void addCandidate(Map<String, ResolvedBounds> candidates, String code, float left, float right,
                             float top, float bottom, int width, int height) {
        float preferredSide = Math.max(MIN_ICON_SIDE, 46 * Math.min(width / 3840f, height / 1986f));
        float side = Math.min(preferredSide, .8f * Math.min(right - left, bottom - top));
        if (side >= MIN_ICON_SIDE) {
            candidates.put(code, new ResolvedBounds((left + right) / 2, (top + bottom) / 2, side, side));
        }
    }

    static Map<String, ControlBounds> withoutOverlaps(Map<String, ResolvedBounds> candidates,
                                                       List<ResolvedBounds> occupied, int width, int height) {
        var placements = new LinkedHashMap<String, ControlBounds>();
        candidates.forEach((code, bounds) -> {
            // Leave colliding candidates in Cooling so order never decides which can be clicked.
            boolean overlaps = occupied.stream().anyMatch(other -> overlaps(bounds, other))
                    || candidates.values().stream().anyMatch(other -> other != bounds && overlaps(bounds, other));
            if (!overlaps) {
                placements.put(code, ControlBounds.relative(bounds.x() / width, bounds.y() / height,
                        bounds.width() / height, bounds.height() / height));
            }
        });
        return placements;
    }

    private static boolean overlaps(ResolvedBounds bounds, ResolvedBounds other) {
        return Math.abs(bounds.x() - other.x()) < (bounds.width() + other.width()) / 2
                && Math.abs(bounds.y() - other.y()) < (bounds.height() + other.height()) / 2;
    }
}
