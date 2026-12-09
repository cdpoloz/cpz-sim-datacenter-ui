package com.cpz.sim.datacenter.ui.config;

import com.cpz.sim.datacenter.health.HealthThreshold;
import com.cpz.sim.datacenter.health.ServerHealthOptions;

import java.util.Objects;
import java.util.Properties;

/** Reads the required server health thresholds for both map views. */
public final class ServerHealthOptionsLoader {
    private ServerHealthOptionsLoader() {
    }

    public static ServerHealthOptions load(Properties properties) {
        return new ServerHealthOptions(
                threshold(properties, "simulation.health.utilization.alert-threshold",
                        "simulation.health.utilization.recovery-threshold"),
                threshold(properties, "simulation.health.temperature.alert-threshold-celsius",
                        "simulation.health.temperature.recovery-threshold-celsius"),
                threshold(properties, "simulation.health.temperature.critical-alert-threshold-celsius",
                        "simulation.health.temperature.critical-recovery-threshold-celsius")
        );
    }

    private static HealthThreshold threshold(Properties properties, String activationKey, String recoveryKey) {
        return new HealthThreshold(requiredDouble(properties, activationKey), requiredDouble(properties, recoveryKey));
    }

    private static double requiredDouble(Properties properties, String key) {
        return Double.parseDouble(Objects.requireNonNull(properties.getProperty(key), key));
    }
}
