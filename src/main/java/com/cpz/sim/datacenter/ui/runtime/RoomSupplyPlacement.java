package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.geometry.ControlBounds;
import com.cpz.processing.controls.controls.geometry.ResolvedBounds;
import com.cpz.sim.datacenter.config.definition.CoolingConfigDefinition;
import com.cpz.sim.datacenter.config.definition.CoolingZoneInfluenceConfigDefinition;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Infers map positions from configured coverage and the current room geometry. */
final class RoomSupplyPlacement {
    private RoomSupplyPlacement() { }

    static Map<String, ControlBounds> resolve(CoolingConfigDefinition cooling, RoomMap.Geometry geometry,
                                               int width, int height) {
        var columns = List.copyOf(geometry.columns().keySet());
        var rows = List.copyOf(geometry.rows().keySet());
        var zoneRacks = RoomFanPlacement.zoneRacks(cooling, geometry);
        var candidates = new LinkedHashMap<String, ResolvedBounds>();
        for (var unit : cooling.supplyUnits()) {
            var peakRacks = new ArrayList<RoomMap.Placement>();
            var coveredColumns = new HashSet<String>();
            double peakWeight = unit.influences().stream()
                    .mapToDouble(CoolingZoneInfluenceConfigDefinition::weight).max().orElse(0);
            if (peakWeight <= 0) continue;
            for (var influence : unit.influences()) {
                if (influence.weight() <= 0) continue;
                var racks = zoneRacks.getOrDefault(influence.zoneCode(), List.of());
                racks.forEach(p -> coveredColumns.add(p.rack().location().column()));
                if (influence.weight() == peakWeight) {
                    // A missing peak zone leaves the height unresolved even if another zone ties it.
                    if (racks.isEmpty()) {
                        peakRacks.clear();
                        break;
                    }
                    peakRacks.addAll(racks);
                }
            }
            if (peakRacks.isEmpty() || coveredColumns.size() != 2) continue;
            var pair = columns.stream().filter(coveredColumns::contains).toList();
            if (columns.indexOf(pair.getLast()) - columns.indexOf(pair.getFirst()) != 1) continue;
            var peakRows = peakRacks.stream().map(p -> rows.indexOf(p.rack().row())).distinct().sorted().toList();
            if (peakRows.getLast() - peakRows.getFirst() + 1 != peakRows.size()) continue;

            var left = geometry.columns().get(pair.getFirst()).resolve(width, height);
            var right = geometry.columns().get(pair.getLast()).resolve(width, height);
            float gapStart = RoomFanPlacement.outlineRight(left);
            float gapEnd = RoomFanPlacement.outlineLeft(right);
            float top = Float.POSITIVE_INFINITY, bottom = Float.NEGATIVE_INFINITY;
            for (var rack : peakRacks) {
                var bounds = rack.bounds().resolve(width, height);
                top = Math.min(top, bounds.y() - bounds.height() / 2);
                bottom = Math.max(bottom, bounds.y() + bounds.height() / 2);
            }
            RoomFanPlacement.addCandidate(candidates, unit.code(), gapStart, gapEnd, top, bottom, width, height);
        }
        return RoomFanPlacement.withoutOverlaps(candidates, List.of(), width, height);
    }
}
