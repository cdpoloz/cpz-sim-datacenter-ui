package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.sim.datacenter.history.DatacenterSimulationStepSnapshot;
import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.sim.datacenter.model.ServerLocation;
import com.cpz.sim.datacenter.snapshot.ServerTemperatureSnapshot;
import com.cpz.sim.datacenter.ui.ui.MetricPresentation;

import java.util.Comparator;
import java.util.List;

/** Projects the recorded samples into the values shown by the history charts. */
final class TrendData {
    record AisleSample(double averageTemperature) { }
    record Sample(long tick, double server, double average, double air, double itWatts, double facilityWatts) { }

    static List<AisleSample> aisle(List<DatacenterSimulationStepSnapshot> history, String aisle) {
        return history.stream().map(step -> new AisleSample(step.operationalSnapshot().findServerGroup(aisle)
                .filter(group -> group.hasOnlineServers()).map(group -> group.averageOnlineTemperatureCelsius())
                .orElse(Double.NaN))).toList();
    }

    static ServerLocation hottestServer(DatacenterSimulationStepSnapshot step, RackLocation rack) {
        return step.temperatureSnapshot().servers().stream()
                .filter(server -> server.location().rackLocation().equals(rack))
                .max(Comparator.comparingDouble(ServerTemperatureSnapshot::temperatureCelsius))
                .map(ServerTemperatureSnapshot::location).orElse(null);
    }

    static List<Sample> project(List<DatacenterSimulationStepSnapshot> history, ServerLocation selectedServer) {
        return history.stream().map(step -> sample(step, selectedServer)).toList();
    }

    static Sample sample(DatacenterSimulationStepSnapshot step, ServerLocation selectedServer) {
        var snapshot = step.operationalSnapshot();
        double server = selectedServer == null ? Double.NaN : step.temperatureSnapshot().servers().stream()
                .filter(sample -> sample.location().equals(selectedServer))
                .mapToDouble(ServerTemperatureSnapshot::temperatureCelsius).findFirst().orElse(Double.NaN);
        return new Sample(step.tickIndex(), server, MetricPresentation.onlineAverageTemperatureCelsius(snapshot),
                snapshot.roomAirTemperatureCelsius(), snapshot.currentItPowerWatts(),
                snapshot.totalFacilityPowerWatts());
    }
}
