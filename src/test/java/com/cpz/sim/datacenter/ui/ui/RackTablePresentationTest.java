package com.cpz.sim.datacenter.ui.ui;

import com.cpz.sim.datacenter.health.ServerAlertPolicy;
import com.cpz.sim.datacenter.health.ServerAlertReason;
import com.cpz.sim.datacenter.health.ThermalAlertLevel;
import com.cpz.sim.datacenter.input.DatacenterDataInputMode;
import com.cpz.sim.datacenter.input.PowerInputGranularity;
import com.cpz.sim.datacenter.input.TemperatureInputGranularity;
import com.cpz.sim.datacenter.model.HardwareStatus;
import com.cpz.sim.datacenter.model.RackCode;
import com.cpz.sim.datacenter.model.ThermalProtectionState;
import com.cpz.sim.datacenter.snapshot.ServerHealthSnapshot;
import com.cpz.sim.datacenter.ui.ui.RackTablePresentation.Headings;
import com.cpz.sim.datacenter.ui.ui.RackTablePresentation.Status;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static com.cpz.sim.datacenter.input.DatacenterDataInputMode.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RackTablePresentationTest {
    @Test
    void marksInferredColumnsByEffectiveModeAndGranularity() {
        assertHeadings(UTILIZATION_DRIVEN, PowerInputGranularity.SERVER, TemperatureInputGranularity.RACK,
                "TEMP", "LOAD", "POWER (i)");
        assertHeadings(POWER_DRIVEN, PowerInputGranularity.SERVER, TemperatureInputGranularity.RACK,
                "TEMP", "LOAD (i)", "POWER");
        assertHeadings(POWER_DRIVEN, PowerInputGranularity.RACK, TemperatureInputGranularity.RACK,
                "TEMP", "LOAD (i)", "POWER (i)");
        assertHeadings(TEMPERATURE_DRIVEN, PowerInputGranularity.SERVER, TemperatureInputGranularity.RACK,
                "TEMP (i)", "LOAD (i)", "POWER (i)");
        assertHeadings(TEMPERATURE_DRIVEN, PowerInputGranularity.SERVER, TemperatureInputGranularity.AISLE,
                "TEMP", "LOAD (i)", "POWER (i)");
    }

    @Test
    void statusFollowsAlertPolicyAndThermalProtectionBeforeOffline() {
        var policy = ServerAlertPolicy.defaults();
        var hiddenLoadPolicy = new ServerAlertPolicy(false);
        var highLoad = Set.of(ServerAlertReason.HIGH_UTILIZATION);
        var hot = Set.of(ServerAlertReason.HIGH_TEMPERATURE);
        var normal = health(HardwareStatus.OK, Set.of(), ThermalProtectionState.NORMAL);
        var loadAlert = health(HardwareStatus.ALERT, highLoad, ThermalProtectionState.NORMAL);
        var offline = health(HardwareStatus.OFFLINE, hot, ThermalProtectionState.NORMAL);
        var shutdown = health(HardwareStatus.OFFLINE, hot, ThermalProtectionState.SHUTDOWN);
        var throttled = health(HardwareStatus.OK, Set.of(), ThermalProtectionState.THROTTLED);
        assertEquals(Status.EMPTY, RackTablePresentation.status(false, null, policy));
        assertEquals(Status.UNAVAILABLE, RackTablePresentation.status(true, null, policy));
        assertEquals(Status.OK, RackTablePresentation.status(true, normal, policy));
        assertEquals(Status.ALERT, RackTablePresentation.status(true, loadAlert, policy));
        assertEquals(Status.OK, RackTablePresentation.status(true, loadAlert, hiddenLoadPolicy));
        assertEquals(Status.OFFLINE, RackTablePresentation.status(true, offline, policy));
        assertEquals(Status.ALERT, RackTablePresentation.status(true, shutdown, policy));
        assertEquals(Status.ALERT, RackTablePresentation.status(true, throttled, policy));
    }

    private static void assertHeadings(DatacenterDataInputMode mode, PowerInputGranularity power,
                                       TemperatureInputGranularity temperature, String tempLabel,
                                       String loadLabel, String powerLabel) {
        assertEquals(new Headings(tempLabel, loadLabel, powerLabel),
                RackTablePresentation.headings(mode, power, temperature), mode + " " + power + " " + temperature);
    }

    private static ServerHealthSnapshot health(HardwareStatus status, Set<ServerAlertReason> reasons,
                                               ThermalProtectionState protection) {
        var thermal = reasons.contains(ServerAlertReason.HIGH_TEMPERATURE)
                ? ThermalAlertLevel.ELEVATED : ThermalAlertLevel.NORMAL;
        return new ServerHealthSnapshot("server", "C01", new RackCode("R01"), "S01",
                status, reasons, .5, 50, thermal, protection);
    }
}
