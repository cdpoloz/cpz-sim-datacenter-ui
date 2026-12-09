package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.sim.datacenter.config.definition.DatacenterDefinition;
import com.cpz.sim.datacenter.factory.*;
import com.cpz.sim.datacenter.health.*;
import com.cpz.sim.datacenter.history.*;
import com.cpz.sim.datacenter.input.*;
import com.cpz.sim.datacenter.snapshot.*;
import com.cpz.sim.datacenter.system.*;
import com.cpz.sim.datacenter.temperature.*;
import com.cpz.sim.datacenter.ui.simulation.*;
import com.cpz.sim.datacenter.ui.controls.RackCoolingTooltip;
import com.cpz.sim.datacenter.ui.ui.MetricPresentation;
import com.cpz.sim.datacenter.ui.ui.UiFormatContainer;
import com.cpz.sim.datacenter.workload.*;
import com.cpz.sim.datacenter.cooling.CoolingUnitType;
import com.cpz.sim.datacenter.cooling.RackCoolingUnitDefinition;
import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.sim.foundation.engine.SimulationEngine;
import com.cpz.sim.foundation.time.SimulationClock;
import com.cpz.utils.noise.*;
import java.time.Duration;
import java.util.*;

/** Runtime-only composition of the same backend systems used by the classic mode. */
public final class RuntimeSession {
    private final SimulationEngine engine;
    private final DatacenterSimulationHistoryRecorder recorder;
    private DatacenterSimulationStepSnapshot snapshot;
    private final TemperatureRange range;
    private final String temperatureFormat;
    private final String percentageFormat;
    private final String airflowFormat;
    private final String powerKwFormat;
    private final UiFormatContainer overviewFormats = new UiFormatContainer();
    private final double temperatureWarning;
    private final float rackCoolingTooltipTextSize;
    private final Map<com.cpz.sim.datacenter.model.ServerLocation, com.cpz.sim.datacenter.model.ServerRole> serverRoles;
    private final DatacenterDefinition definition;
    private final CoolingSystem cooling;
    private final List<Unit> coolingUnits;
    private final SimulationThermalPipeline thermalPipeline;
    record Unit(String code, CoolingUnitType type) { }
    record RackCooling(RackCoolingUnitDefinition definition, boolean enabled, double electricalWatts,
                       Optional<RackCoolingUnitThermalSnapshot> lastTick) { }

    public RuntimeSession(DatacenterDefinition definition, Properties props) {
        this.definition = definition;
        rackCoolingTooltipTextSize = RackCoolingTooltip.relativeTextSize(props);
        temperatureFormat = Objects.requireNonNull(props.getProperty("number.format.temperature"), "number.format.temperature");
        percentageFormat = props.getProperty("number.format.percentage", "%.0f%%");
        powerKwFormat = props.getProperty("number.format.power.kw", "%.2fkW");
        overviewFormats.setTemperature(temperatureFormat);
        overviewFormats.setPercentage(percentageFormat);
        overviewFormats.setPowerKw(powerKwFormat);
        overviewFormats.setPowerMw(props.getProperty("number.format.power.mw", "%.2fMW"));
        temperatureWarning = Double.parseDouble(props.getProperty("simulation.health.temperature.warning-threshold-celsius", "65"));
        airflowFormat = props.getProperty("number.format.airflow", "%.1f / %.1f m³/s");
        var dc = new DatacenterFactory().create(definition);
        serverRoles = dc.getServers().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                com.cpz.sim.datacenter.model.Server::getLocation, com.cpz.sim.datacenter.model.Server::getRole));
        var options = new TemperatureSystemOptionsFactory().create(definition);
        range = new TemperatureRangeCalculator().calculate(dc, options);
        cooling = new CoolingSystem(new CoolingConfigurationFactory().create(definition, dc)
                .orElseThrow(() -> new IllegalStateException("The datacenter configuration does not contain a cooling block.")));
        coolingUnits = cooling.configuration().units().stream()
                .filter(unit -> unit.type() == CoolingUnitType.SUPPLY || unit.type() == CoolingUnitType.EXHAUST)
                .map(unit -> new Unit(unit.code(), unit.type())).toList();
        var reference = new CoolingSnapshotTemperatureReferenceProvider(cooling.configuration());
        var temperature = new TemperatureSystem(dc, options, new SimpleServerTemperatureModel(), reference);
        var noise = new FractalNoise(new PerlinNoise(1234L), 5, 1.0f, 2.0f, 0.5f);
        WorkloadSource workload = null;
        ServerPowerInputSource power = null;
        switch (definition.dataInputMode()) {
            case UTILIZATION_DRIVEN -> workload = new ScaledWorkloadSource(new NoiseWorkloadSource(noise, .001, .2f, .9f), new WorkloadFactorProviderFactory().create(definition));
            case POWER_DRIVEN -> power = new NoiseServerPowerInputSource(noise, .001, .20, .85);
            case TEMPERATURE_DRIVEN -> { }
        }
        engine = new SimulationEngine(new SimulationClock(Duration.ofMinutes(1)));
        var pipeline = new SimulationThermalPipeline(engine, definition, dc, temperature, options, cooling, reference, workload, power);
        thermalPipeline = pipeline;
        var health = new ServerHealthSystem(dc, temperature, new ServerHealthOptions(
                new HealthThreshold(Double.parseDouble(props.getProperty("simulation.health.utilization.alert-threshold")), Double.parseDouble(props.getProperty("simulation.health.utilization.recovery-threshold"))),
                new HealthThreshold(Double.parseDouble(props.getProperty("simulation.health.temperature.alert-threshold-celsius")), Double.parseDouble(props.getProperty("simulation.health.temperature.recovery-threshold-celsius")))));
        var energy = new EnergyConsumptionSystem(dc);
        engine.register(health); engine.register(energy);
        var aisles = definition.layout().hotAisles();
        var groups = aisles == null ? List.<ServerGroupDefinition>of() : aisles.stream()
                .map(aisle -> new ServerGroupDefinition(aisle.code(), dc.getServers().stream()
                        .map(server -> server.getLocation())
                        .filter(location -> aisle.columns().contains(location.column()))
                        .collect(java.util.stream.Collectors.toUnmodifiableSet())))
                .toList();
        recorder = new DatacenterSimulationHistoryRecorder(new EnergyConsumptionSnapshotProvider(dc, energy),
                new TemperatureSnapshotProvider(dc, temperature, options), new HealthSnapshotProvider(dc, health, temperature),
                new DatacenterOperationalSnapshotProvider(dc, groups), pipeline::coolingSnapshot,
                new DatacenterSimulationHistory(), Optional.empty(), pipeline::coupledThermalSnapshot);
        step(); // As in the classic mode, establish thermal state before the first frame.
    }
    public void step() { engine.step(); snapshot = recorder.record(engine.currentTick()); }
    public DatacenterSimulationStepSnapshot snapshot() { return snapshot; }
    List<DatacenterSimulationStepSnapshot> recentHistory(int count) { return recorder.history().latest(count); }
    public TemperatureRange range() { return range; }
    public String formatTemperature(double value) { return String.format(Locale.ROOT, temperatureFormat, value); }
    String formatRackPower(double watts) { return MetricPresentation.power(watts, powerKwFormat); }
    boolean rackTemperatureWarning(double celsius) { return celsius >= temperatureWarning; }
    String formatPercentage(double fraction) { return String.format(Locale.ROOT, percentageFormat, fraction * 100); }
    String formatAirflow(double supply, double exhaust) { return String.format(Locale.ROOT, airflowFormat, supply, exhaust); }
    Map<com.cpz.sim.datacenter.model.ServerLocation, com.cpz.sim.datacenter.model.ServerRole> serverRoles() { return serverRoles; }
    UiFormatContainer overviewFormats() { return overviewFormats; }
    DatacenterDefinition definition() { return definition; }
    List<Unit> coolingUnits() { return coolingUnits; }
    List<com.cpz.sim.datacenter.cooling.CoolingZoneDefinition> coolingZones() { return cooling.configuration().zones(); }
    boolean coolingEnabled(String code) { return cooling.isEnabled(code); }
    void setCoolingEnabled(String code, boolean enabled) { cooling.setEnabled(code, enabled); }
    long coolingActive(CoolingUnitType type) { return coolingUnits().stream().filter(u -> u.type() == type && cooling.isEnabled(u.code())).count(); }
    boolean coolingGroupEnabled(CoolingUnitType type) {
        return coolingUnits.stream().anyMatch(unit -> unit.type() == type && coolingEnabled(unit.code()));
    }
    void toggleCoolingGroup(CoolingUnitType type) {
        setCoolingGroup(type, !coolingGroupEnabled(type));
    }
    void setCoolingGroup(CoolingUnitType type, boolean enabled) {
        coolingUnits().stream().filter(u -> u.type() == type).forEach(u -> cooling.setEnabled(u.code(), enabled));
    }
    float rackCoolingTooltipTextSize() { return rackCoolingTooltipTextSize; }
    boolean rackCoolingAvailable() { return thermalPipeline.rackCoolingSystem().isPresent(); }
    Optional<RackCooling> rackCooling(RackLocation location) {
        if (location == null) return Optional.empty();
        return thermalPipeline.rackCoolingSystem().flatMap(system -> system.findUnitForRack(location).map(unit ->
                new RackCooling(unit, system.isEnabled(unit.code()), system.currentElectricalPowerWatts(unit.code()),
                        snapshot.operationalSnapshot().rackCoolingSnapshot().flatMap(s -> s.findRack(location)))));
    }
    void setRackCooling(RackLocation location, boolean enabled) {
        if (location == null) return;
        thermalPipeline.rackCoolingSystem().ifPresent(system -> system.findUnitForRack(location)
                .ifPresent(unit -> system.setEnabled(unit.code(), enabled)));
    }
}
