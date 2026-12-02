package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.sim.datacenter.snapshot.RackOperationalSnapshot;
import com.cpz.sim.datacenter.ui.simulation.TemperatureRange;

import java.util.ArrayList;
import java.util.DoubleSummaryStatistics;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Builds one gradient strip for each uninterrupted run of sampled rows. */
final class AisleFloorGradient {
    record Stop(float depth, int color) { }

    private AisleFloorGradient() { }

    static List<List<Stop>> strips(AislePerspective geometry, Map<RackLocation, RackOperationalSnapshot> racks,
                                   TemperatureRange range) {
        var samples = new HashMap<String, DoubleSummaryStatistics>();
        for (var projectedRack : geometry.racks()) {
            var rack = racks.get(projectedRack.location());
            if (rack == null || !Double.isFinite(rack.representativeTemperatureCelsius())) continue;
            samples.computeIfAbsent(projectedRack.model().row(), row -> new DoubleSummaryStatistics())
                    .accept(rack.representativeTemperatureCelsius());
        }

        var rows = geometry.rows();
        var strips = new ArrayList<List<Stop>>();
        List<Stop> strip = null;
        for (int i = 0; i < rows.size(); i++) {
            var row = rows.get(i);
            var sample = samples.get(row.text());
            if (sample == null) continue;

            int color = RackDisplay.thermalColor(sample.getAverage(), range);
            // The label and its sample share a depth. Each band spans one projected row.
            if (strip == null) {
                strip = new ArrayList<>();
                strips.add(strip);
                strip.add(new Stop(i / (float) rows.size(), color));
            }
            strip.add(new Stop(row.depth(), color));
            if (i + 1 == rows.size() || !samples.containsKey(rows.get(i + 1).text())) {
                strip.add(new Stop((i + 1) / (float) rows.size(), color));
                strip = null;
            }
        }
        return strips;
    }
}
