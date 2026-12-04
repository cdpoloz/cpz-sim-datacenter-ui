package com.cpz.sim.datacenter.ui.ui;

import com.cpz.sim.datacenter.config.definition.DatacenterDefinition;
import com.cpz.sim.datacenter.health.ServerAlertPolicy;
import com.cpz.sim.datacenter.input.DatacenterDataInputMode;
import com.cpz.sim.datacenter.input.PowerInputGranularity;
import com.cpz.sim.datacenter.input.TemperatureInputGranularity;
import com.cpz.sim.datacenter.model.HardwareStatus;
import com.cpz.sim.datacenter.snapshot.ServerHealthSnapshot;

/** Display rules shared by the CLASSIC and RUNTIME selected-rack tables. */
public final class RackTablePresentation {
    public static final String INFERRED_LEGEND = "(i): inferred";

    public enum Status { EMPTY, OFFLINE, OK, ALERT, UNAVAILABLE }

    public record Headings(String temperature, String load, String power) { }

    private RackTablePresentation() { }

    public static Headings headings(DatacenterDefinition definition) {
        return headings(definition.dataInputMode(), definition.powerInputGranularity(),
                definition.temperatureInputGranularity());
    }

    static Headings headings(DatacenterDataInputMode mode, PowerInputGranularity power,
                             TemperatureInputGranularity temperature) {
        return switch (mode) {
            case UTILIZATION_DRIVEN -> new Headings("TEMP", "LOAD", "POWER (i)");
            case POWER_DRIVEN -> new Headings("TEMP", "LOAD (i)", power == PowerInputGranularity.RACK ? "POWER (i)" : "POWER");
            case TEMPERATURE_DRIVEN -> new Headings(temperature == TemperatureInputGranularity.RACK ? "TEMP (i)" : "TEMP",
                    "LOAD (i)", "POWER (i)");
        };
    }

    public static Status status(boolean installed, ServerHealthSnapshot health, ServerAlertPolicy policy) {
        if (!installed) return Status.EMPTY;
        if (health == null) return Status.UNAVAILABLE;
        if (HealthPresentation.hasActiveCondition(health, policy)) return Status.ALERT;
        return health.status() == HardwareStatus.OFFLINE ? Status.OFFLINE : Status.OK;
    }
}
