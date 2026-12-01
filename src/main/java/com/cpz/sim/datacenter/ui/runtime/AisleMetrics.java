package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.sim.datacenter.model.ServerLocation;
import com.cpz.sim.datacenter.snapshot.ServerGroupOperationalSnapshot;
import java.util.Locale;
import java.util.Optional;
import java.util.function.DoubleFunction;

/** Formats backend values without changing their population or aggregation. */
record AisleMetrics(String average, String maximum, String load, String status,
                    Optional<ServerLocation> maximumLocation) {
    static AisleMetrics from(ServerGroupOperationalSnapshot group, DoubleFunction<String> temperature) {
        if (group == null) return new AisleMetrics("--", "--", "--", "No data", Optional.empty());
        String status = !group.hasInstalledServers() ? "No servers installed"
                : !group.hasOnlineServers() ? "No online servers" : "";
        String average = value(group.averageOnlineTemperatureCelsius(), temperature);
        String maximum = value(group.maximumTemperatureCelsius(), temperature);
        String load = value(group.averageOnlineUtilization(), v -> String.format(Locale.ROOT, "%.0f%%", 100 * v));
        return new AisleMetrics(average, maximum, load, status, group.maximumTemperatureLocation());
    }

    String locationText() {
        return maximumLocation.map(p -> p.column() + "/" + p.rackCode().value() + "/" + p.slot() + " *")
                .orElse("--");
    }

    private static String value(double value, DoubleFunction<String> format) {
        return Double.isFinite(value) ? format.apply(value) : "--";
    }
}
