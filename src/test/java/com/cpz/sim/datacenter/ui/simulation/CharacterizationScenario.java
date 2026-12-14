package com.cpz.sim.datacenter.ui.simulation;

import com.cpz.sim.datacenter.config.definition.DatacenterDefinition;
import com.cpz.sim.datacenter.config.json.JsonDatacenterConfigLoader;
import com.cpz.sim.datacenter.factory.CoolingConfigurationFactory;
import com.cpz.sim.datacenter.factory.DatacenterFactory;
import com.cpz.sim.datacenter.factory.PowerInputSourceFactory;
import com.cpz.sim.datacenter.factory.TemperatureSystemOptionsFactory;
import com.cpz.sim.datacenter.factory.WorkloadFactorProviderFactory;
import com.cpz.sim.datacenter.health.HealthThreshold;
import com.cpz.sim.datacenter.health.ServerHealthOptions;
import com.cpz.sim.datacenter.history.DatacenterSimulationHistory;
import com.cpz.sim.datacenter.history.DatacenterSimulationHistoryRecorder;
import com.cpz.sim.datacenter.history.DatacenterSimulationStepSnapshot;
import com.cpz.sim.datacenter.input.DatacenterDataInputMode;
import com.cpz.sim.datacenter.input.PowerInputGranularity;
import com.cpz.sim.datacenter.input.ServerPowerInputSource;
import com.cpz.sim.datacenter.input.TemperatureInputGranularity;
import com.cpz.sim.datacenter.model.Datacenter;
import com.cpz.sim.datacenter.model.HardwareStatus;
import com.cpz.sim.datacenter.model.Server;
import com.cpz.sim.datacenter.model.ThermalProtectionState;
import com.cpz.sim.datacenter.snapshot.DatacenterOperationalSnapshotProvider;
import com.cpz.sim.datacenter.snapshot.EnergyConsumptionSnapshotProvider;
import com.cpz.sim.datacenter.snapshot.HealthSnapshotProvider;
import com.cpz.sim.datacenter.snapshot.TemperatureSnapshotProvider;
import com.cpz.sim.datacenter.system.CoolingSystem;
import com.cpz.sim.datacenter.system.EnergyConsumptionSystem;
import com.cpz.sim.datacenter.system.ServerHealthSystem;
import com.cpz.sim.datacenter.system.TemperatureSystem;
import com.cpz.sim.datacenter.temperature.CoolingSnapshotTemperatureReferenceProvider;
import com.cpz.sim.datacenter.temperature.SimpleServerTemperatureModel;
import com.cpz.sim.datacenter.workload.NoiseWorkloadSource;
import com.cpz.sim.datacenter.workload.ScaledWorkloadSource;
import com.cpz.sim.datacenter.workload.WorkloadSource;
import com.cpz.utils.noise.FractalNoise;
import com.cpz.utils.noise.PerlinNoise;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * One admitted interactive composition of the UI, derived from the checked-in datacenter.
 *
 * <p>Every scenario is a deterministic variant of {@code data/config/datacenter.json}: only the
 * input mode, the telemetry granularities, the optional room-air block and the configured thermal
 * protection change. The room, servers, cooling zones and identifiers stay the real ones, so the
 * recorded behaviour characterizes the shipped configuration rather than an invented one.</p>
 *
 * <p>{@link #harness(Path)} assembles the same object graph that {@code SimulationManager} builds
 * for CLASSIC and {@code RuntimeSession} builds for RUNTIME: the shared
 * {@link SimulationThermalPipeline} followed by health and energy, then the history recorder.</p>
 *
 * @author CPZ
 */
public final class CharacterizationScenario {

    /** Source of the deterministic workload and power input used by both interactive modes. */
    private static final long NOISE_SEED = 1234L;

    /**
     * Health thresholds that never activate for the inputs these scenarios produce.
     *
     * <p>The health stage republishes hardware status unconditionally, so it is only observable
     * when the published value differs from the current one. Combining these thresholds with
     * {@link Harness#primeHealthStage()} makes that stage visible on every tick without changing
     * any other stage. Threshold behaviour itself is covered by the health tests.</p>
     */
    private static final ServerHealthOptions SILENT_HEALTH =
            new ServerHealthOptions(new HealthThreshold(1.0, 0.999), new HealthThreshold(1_000.0, 999.0));

    /** Assembled composition plus the probe that observes its stages. */
    public record Harness(
            CharacterizationScenario scenario,
            DatacenterDefinition definition,
            Datacenter datacenter,
            TemperatureSystem temperatures,
            CoolingSystem cooling,
            TickStageProbe engine,
            SimulationThermalPipeline pipeline,
            ServerHealthSystem health,
            EnergyConsumptionSystem energy,
            DatacenterSimulationHistoryRecorder recorder
    ) {

        /** Advances one tick and captures it, as both interactive modes do. */
        public DatacenterSimulationStepSnapshot step() {
            return recorder.record(engine.step());
        }

        /**
         * Marks every available server so the health stage has something to publish.
         *
         * <p>Only hardware status is touched, and only for servers the health stage owns, so no
         * input, thermal or energy stage observes a different value because of it.</p>
         */
        public void primeHealthStage() {
            for (Server server : datacenter.getServers()) {
                if (server.getStatus() == HardwareStatus.OFFLINE) continue;
                if (server.getThermalProtectionState() == ThermalProtectionState.SHUTDOWN) continue;
                server.setStatus(HardwareStatus.ALERT);
            }
        }

        /** Raises the stored temperature of every server without touching any input stage. */
        public void primeTemperatures(double celsius) {
            datacenter.getServers().forEach(server ->
                    temperatures.setTemperatureCelsiusAt(server.getLocation(), celsius));
        }
    }

    private final String id;
    private final DatacenterDataInputMode dataInputMode;
    private final PowerInputGranularity powerInputGranularity;
    private final TemperatureInputGranularity temperatureInputGranularity;
    private final boolean roomAirModel;
    private final boolean thermalProtection;
    private final int expectedSystemCount;
    private final List<String> expectedStages;

    private CharacterizationScenario(
            String id,
            DatacenterDataInputMode dataInputMode,
            PowerInputGranularity powerInputGranularity,
            TemperatureInputGranularity temperatureInputGranularity,
            boolean roomAirModel,
            boolean thermalProtection,
            int expectedSystemCount,
            List<String> expectedStages
    ) {
        this.id = id;
        this.dataInputMode = dataInputMode;
        this.powerInputGranularity = powerInputGranularity;
        this.temperatureInputGranularity = temperatureInputGranularity;
        this.roomAirModel = roomAirModel;
        this.thermalProtection = thermalProtection;
        this.expectedSystemCount = expectedSystemCount;
        this.expectedStages = List.copyOf(expectedStages);
    }

    /**
     * Returns every admitted combination of input mode, granularity, room-air model and protection.
     *
     * <p>The axes are covered without a cartesian product: granularity and protection alternate
     * across the room-air variants of each input mode. {@code TEMPERATURE_DRIVEN} appears only
     * without the coupled room, which is the only admitted shape for that mode.</p>
     */
    public static List<CharacterizationScenario> admitted() {
        return List.of(
                new CharacterizationScenario("UTILIZATION-legacy-SERVER-unprotected",
                        DatacenterDataInputMode.UTILIZATION_DRIVEN, PowerInputGranularity.SERVER,
                        TemperatureInputGranularity.RACK, false, false, 6,
                        List.of("utilization", "power", "cooling", "temperature", "status", "energy")),
                new CharacterizationScenario("UTILIZATION-legacy-RACK-unprotected",
                        DatacenterDataInputMode.UTILIZATION_DRIVEN, PowerInputGranularity.RACK,
                        TemperatureInputGranularity.RACK, false, false, 6,
                        List.of("utilization", "power", "cooling", "temperature", "status", "energy")),
                new CharacterizationScenario("UTILIZATION-legacy-SERVER-protected",
                        DatacenterDataInputMode.UTILIZATION_DRIVEN, PowerInputGranularity.SERVER,
                        TemperatureInputGranularity.RACK, false, true, 7,
                        List.of("protection", "utilization", "power", "cooling", "temperature", "status", "energy")),
                new CharacterizationScenario("UTILIZATION-coupled-SERVER-unprotected",
                        DatacenterDataInputMode.UTILIZATION_DRIVEN, PowerInputGranularity.SERVER,
                        TemperatureInputGranularity.RACK, true, false, 5,
                        List.of("utilization", "power", "temperature+cooling", "status", "energy")),
                new CharacterizationScenario("UTILIZATION-coupled-RACK-protected",
                        DatacenterDataInputMode.UTILIZATION_DRIVEN, PowerInputGranularity.RACK,
                        TemperatureInputGranularity.RACK, true, true, 6,
                        List.of("protection", "utilization", "power", "temperature+cooling", "status", "energy")),
                new CharacterizationScenario("POWER-legacy-SERVER-unprotected",
                        DatacenterDataInputMode.POWER_DRIVEN, PowerInputGranularity.SERVER,
                        TemperatureInputGranularity.RACK, false, false, 5,
                        List.of("utilization+power", "cooling", "temperature", "status", "energy")),
                new CharacterizationScenario("POWER-legacy-RACK-protected",
                        DatacenterDataInputMode.POWER_DRIVEN, PowerInputGranularity.RACK,
                        TemperatureInputGranularity.RACK, false, true, 6,
                        List.of("protection", "utilization+power", "cooling", "temperature", "status", "energy")),
                new CharacterizationScenario("POWER-coupled-SERVER-unprotected",
                        DatacenterDataInputMode.POWER_DRIVEN, PowerInputGranularity.SERVER,
                        TemperatureInputGranularity.RACK, true, false, 4,
                        List.of("utilization+power", "temperature+cooling", "status", "energy")),
                new CharacterizationScenario("POWER-coupled-RACK-protected",
                        DatacenterDataInputMode.POWER_DRIVEN, PowerInputGranularity.RACK,
                        TemperatureInputGranularity.RACK, true, true, 5,
                        List.of("protection", "utilization+power", "temperature+cooling", "status", "energy")),
                new CharacterizationScenario("TEMPERATURE-legacy-RACK-protected",
                        DatacenterDataInputMode.TEMPERATURE_DRIVEN, PowerInputGranularity.SERVER,
                        TemperatureInputGranularity.RACK, false, true, 4,
                        List.of("utilization+power+temperature", "cooling", "status", "energy")),
                new CharacterizationScenario("TEMPERATURE-legacy-AISLE-unprotected",
                        DatacenterDataInputMode.TEMPERATURE_DRIVEN, PowerInputGranularity.SERVER,
                        TemperatureInputGranularity.AISLE, false, false, 4,
                        List.of("utilization+power+temperature", "cooling", "status", "energy")));
    }

    /** Returns the admitted scenario with the given identifier. */
    public static CharacterizationScenario named(String id) {
        return admitted().stream().filter(scenario -> scenario.id.equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown scenario: " + id));
    }

    /** Returns a copy of this scenario using another power-input granularity. */
    public CharacterizationScenario withPowerInputGranularity(PowerInputGranularity granularity) {
        return new CharacterizationScenario(id + "-" + granularity, dataInputMode, granularity,
                temperatureInputGranularity, roomAirModel, thermalProtection, expectedSystemCount, expectedStages);
    }

    public String id() {
        return id;
    }

    public DatacenterDataInputMode dataInputMode() {
        return dataInputMode;
    }

    public boolean roomAirModel() {
        return roomAirModel;
    }

    public boolean thermalProtection() {
        return thermalProtection;
    }

    public int expectedSystemCount() {
        return expectedSystemCount;
    }

    public List<String> expectedStages() {
        return expectedStages;
    }

    /** Writes this scenario's datacenter file under the given directory and loads it. */
    public DatacenterDefinition definition(Path directory) throws IOException {
        return new JsonDatacenterConfigLoader().load(file(directory));
    }

    /** Writes this scenario's datacenter file under the given directory. */
    public Path file(Path directory) throws IOException {
        return write(directory, id, root -> {
            root.put("dataInputMode", dataInputMode.name());
            root.put("powerInputGranularity", powerInputGranularity.name());
            root.put("temperatureInputGranularity", temperatureInputGranularity.name());
            if (!thermalProtection)
                root.path("serverModels").forEach(model -> ((ObjectNode) model).remove("thermalProtection"));
            if (!roomAirModel) {
                root.remove("roomAirTemperature");
                // Dedicated rack cooling is only defined for the coupled room pipeline.
                root.remove("rackCooling");
            }
        });
    }

    /**
     * Derives a datacenter file from the checked-in configuration.
     *
     * @param directory writable directory for the derived file
     * @param name file name without extension
     * @param customization mutation applied to the parsed configuration
     * @return the loaded definition
     */
    public static DatacenterDefinition load(Path directory, String name, java.util.function.Consumer<ObjectNode> customization)
            throws IOException {
        return new JsonDatacenterConfigLoader().load(write(directory, name, customization));
    }

    /**
     * Writes a datacenter file derived from the checked-in configuration.
     *
     * @param directory writable directory for the derived file
     * @param name file name without extension
     * @param customization mutation applied to the parsed configuration
     * @return the written file, usable by the interactive compositions
     */
    public static Path write(Path directory, String name, java.util.function.Consumer<ObjectNode> customization)
            throws IOException {
        var mapper = JsonMapper.builder().build();
        ObjectNode root = (ObjectNode) mapper.readTree(Files.readString(Path.of("data/config/datacenter.json")));
        customization.accept(root);
        Path file = directory.resolve(name + ".json");
        Files.writeString(file, root.toString());
        return file;
    }

    /** Assembles the composition under test with a probing engine. */
    public Harness harness(Path directory) throws IOException {
        return harness(definition(directory));
    }

    /** Assembles the composition under test for an already loaded definition. */
    public Harness harness(DatacenterDefinition definition) {
        Datacenter datacenter = new DatacenterFactory().create(definition);
        var options = new TemperatureSystemOptionsFactory().create(definition);
        var cooling = new CoolingSystem(new CoolingConfigurationFactory().create(definition, datacenter).orElseThrow());
        var reference = new CoolingSnapshotTemperatureReferenceProvider(cooling.configuration());
        var temperatures = new TemperatureSystem(datacenter, options, new SimpleServerTemperatureModel(), reference);
        var noise = new FractalNoise(new PerlinNoise(NOISE_SEED), 5, 1.0f, 2.0f, 0.5f);
        WorkloadSource workload = null;
        ServerPowerInputSource power = null;
        switch (definition.dataInputMode()) {
            case UTILIZATION_DRIVEN -> workload = new ScaledWorkloadSource(
                    new NoiseWorkloadSource(noise, 0.001, 0.2f, 0.9f),
                    new WorkloadFactorProviderFactory().create(definition));
            case POWER_DRIVEN -> power = new PowerInputSourceFactory()
                    .create(definition, datacenter, noise, 0.001, 0.20, 0.85);
            case TEMPERATURE_DRIVEN -> { }
        }
        var engine = new TickStageProbe(new com.cpz.sim.foundation.time.SimulationClock(tickDuration()), datacenter, temperatures);
        var pipeline = new SimulationThermalPipeline(engine, definition, datacenter, temperatures, options,
                cooling, reference, workload, power);
        var health = new ServerHealthSystem(datacenter, temperatures, SILENT_HEALTH);
        var energy = new EnergyConsumptionSystem(datacenter);
        engine.register(health);
        engine.register(energy);
        engine.observeCoolingCapture(pipeline::coolingSnapshot);
        engine.observeAccumulatedEnergy(energy::getConsumedEnergyWh);
        var recorder = new DatacenterSimulationHistoryRecorder(
                new EnergyConsumptionSnapshotProvider(datacenter, energy),
                new TemperatureSnapshotProvider(datacenter, temperatures, options),
                new HealthSnapshotProvider(datacenter, health, temperatures),
                new DatacenterOperationalSnapshotProvider(datacenter, serverGroups(definition, datacenter)),
                pipeline::coolingSnapshot, new DatacenterSimulationHistory(), Optional.empty(),
                pipeline::coupledThermalSnapshot);
        return new Harness(this, definition, datacenter, temperatures, cooling, engine, pipeline,
                health, energy, recorder);
    }

    private static List<com.cpz.sim.datacenter.snapshot.ServerGroupDefinition> serverGroups(
            DatacenterDefinition definition, Datacenter datacenter) {
        var aisles = definition.layout().hotAisles();
        if (aisles == null) return List.of();
        return aisles.stream().map(aisle -> new com.cpz.sim.datacenter.snapshot.ServerGroupDefinition(
                aisle.code(), datacenter.getServers().stream().map(Server::getLocation)
                .filter(location -> aisle.columns().contains(location.column()))
                .collect(java.util.stream.Collectors.toUnmodifiableSet()))).toList();
    }

    /** Returns the simulation tick duration both interactive modes configure. */
    public static Duration tickDuration() {
        return Duration.ofMinutes(1);
    }

    @Override
    public String toString() {
        return id;
    }
}
