package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.geometry.ControlBounds;
import com.cpz.processing.controls.controls.geometry.ResolvedBounds;
import com.cpz.sim.datacenter.config.definition.CoolingConfigDefinition;
import com.cpz.sim.datacenter.config.definition.CoolingZoneInfluenceConfigDefinition;

import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class RoomExhaustPlacement {
    private RoomExhaustPlacement() { }

    static Map<String, ControlBounds> resolve(CoolingConfigDefinition cooling, RoomMap room, RoomMap.Geometry geometry,
                                               Map<String, ControlBounds> supply, int width, int height) {
        var columns = geometry.columns().keySet().stream()
                .sorted(Comparator.comparingDouble(c -> geometry.columns().get(c).resolve(width, height).x())).toList();
        var rows = geometry.rows().keySet().stream()
                .sorted(Comparator.comparingDouble(r -> geometry.rows().get(r).resolve(width, height).y())).toList();
        float rowLabelRight = RoomMap.rowLabelRight(width);
        // Use the same clearance beyond the grid on both sides, inside the room frame.
        float exteriorMargin = geometry.columns().get(columns.getFirst()).resolve(width, height).x() - rowLabelRight;
        float legendTop = RoomMapArtwork.legendTop(height);
        var lastRow = geometry.rows().get(rows.getLast()).resolve(width, height);
        float lowerBandHeight = legendTop - (lastRow.y() + lastRow.height() / 2);
        var zoneRacks = RoomFanPlacement.zoneRacks(cooling, geometry);
        var candidates = new LinkedHashMap<String, ResolvedBounds>();
        for (var unit : cooling.exhaustUnits()) {
            var coveredColumns = new HashSet<String>();
            var peakRows = new HashSet<String>();
            double peakWeight = unit.influences().stream()
                    .mapToDouble(CoolingZoneInfluenceConfigDefinition::weight).max().orElse(0);
            boolean unresolved = false;
            for (var influence : unit.influences()) {
                if (influence.weight() <= 0) continue;
                var racks = zoneRacks.getOrDefault(influence.zoneCode(), List.of());
                if (racks.isEmpty()) {
                    unresolved = true;
                    break;
                }
                racks.forEach(p -> coveredColumns.add(p.rack().location().column()));
                if (influence.weight() == peakWeight) racks.forEach(p -> peakRows.add(p.rack().row()));
            }
            if (unresolved || peakRows.isEmpty()) continue;

            long matchingAisles = room.hotAisles().stream()
                    .filter(aisle -> Set.copyOf(aisle.columns()).equals(coveredColumns)).count();
            if (matchingAisles != 1) continue;

            var aisleColumns = columns.stream().filter(coveredColumns::contains).toList();
            var first = geometry.columns().get(aisleColumns.getFirst()).resolve(width, height);
            float left, right;
            if (aisleColumns.size() == 2
                    && columns.indexOf(aisleColumns.getLast()) - columns.indexOf(aisleColumns.getFirst()) == 1) {
                var second = geometry.columns().get(aisleColumns.getLast()).resolve(width, height);
                left = RoomFanPlacement.outlineRight(first);
                right = RoomFanPlacement.outlineLeft(second);
            } else if (aisleColumns.size() == 1 && columns.size() > 1 && aisleColumns.getFirst().equals(columns.getFirst())) {
                left = rowLabelRight;
                right = RoomFanPlacement.outlineLeft(first);
            } else if (aisleColumns.size() == 1 && columns.size() > 1 && aisleColumns.getFirst().equals(columns.getLast())) {
                left = RoomFanPlacement.outlineRight(first);
                right = first.x() + first.width() + exteriorMargin;
            } else {
                continue;
            }

            var aisleRows = new HashSet<String>();
            for (var placement : geometry.racks()) {
                if (coveredColumns.contains(placement.rack().location().column())) aisleRows.add(placement.rack().row());
            }
            var peak = rows.stream().filter(peakRows::contains).toList();
            if (rows.indexOf(peak.getLast()) - rows.indexOf(peak.getFirst()) + 1 != peak.size()) continue;
            var aisle = rows.stream().filter(aisleRows::contains).toList();
            boolean touchesTop = peak.getFirst().equals(aisle.getFirst());
            boolean touchesBottom = peak.getLast().equals(aisle.getLast());
            if (touchesTop == touchesBottom) continue;

            if (touchesTop) {
                float labelY = RoomMap.columnLabelY(first);
                float gridTop = first.y() + first.height();
                RoomFanPlacement.addCandidate(candidates, unit.code(), left, right, 2 * labelY - gridTop,
                        gridTop, width, height);
            } else {
                var end = geometry.rows().get(aisle.getLast()).resolve(width, height);
                float rowBottom = end.y() + end.height() / 2;
                RoomFanPlacement.addCandidate(candidates, unit.code(), left, right, rowBottom,
                        Math.min(rowBottom + lowerBandHeight, legendTop), width, height);
            }
        }
        var occupied = supply.values().stream().map(bounds -> bounds.resolve(width, height)).toList();
        return RoomFanPlacement.withoutOverlaps(candidates, occupied, width, height);
    }
}
