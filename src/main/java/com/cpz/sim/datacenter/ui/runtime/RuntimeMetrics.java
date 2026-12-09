package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.sim.datacenter.config.definition.HotAisleDefinition;
import com.cpz.sim.datacenter.cooling.CoolingZoneDefinition;
import com.cpz.sim.datacenter.snapshot.*;
import java.util.*;

/** Selects backend groups and formats values; no physical aggregation occurs here. */
final class RuntimeMetrics {
    record AisleCooling(List<String> zones, Optional<CoolingZoneGroupSnapshot> group) { }
    static AisleCooling aisle(HotAisleDefinition aisle, List<CoolingZoneDefinition> zones, Optional<CoolingSnapshot> snapshot) {
        if (aisle == null) return new AisleCooling(List.of(), Optional.empty());
        var columns = Set.copyOf(aisle.columns());
        var matching = zones.stream().filter(z -> z.serverLocations().stream().anyMatch(s -> columns.contains(s.column()))).toList();
        var codes = matching.stream().map(CoolingZoneDefinition::code).distinct().sorted().toList();
        var group = snapshot.filter(s -> !codes.isEmpty() && codes.stream().allMatch(code -> s.findZone(code).isPresent()))
                .map(s -> s.aggregateZones(aisle.code(), codes));
        return new AisleCooling(codes, group);
    }
}
