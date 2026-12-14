package com.cpz.sim.datacenter.ui.ui;

import com.cpz.sim.datacenter.config.definition.DatacenterDefinition;
import com.cpz.sim.datacenter.config.json.JsonDatacenterConfigLoader;
import com.cpz.sim.datacenter.factory.TemperatureInputSourceFactory;
import com.cpz.sim.datacenter.health.ServerAlertReason;
import com.cpz.sim.datacenter.history.DatacenterSimulationStepSnapshot;
import com.cpz.sim.datacenter.model.HardwareStatus;
import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.sim.datacenter.snapshot.CoolingUnitSnapshot;
import com.cpz.sim.datacenter.snapshot.HealthSnapshot;
import com.cpz.sim.datacenter.ui.runtime.RuntimeSession;
import com.cpz.sim.datacenter.ui.simulation.CharacterizationScenario;
import com.cpz.sim.datacenter.ui.simulation.SimulationContainer;
import com.cpz.sim.datacenter.ui.simulation.SimulationManager;
import com.cpz.sim.foundation.time.SimulationTick;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Characterizes what CLASSIC and RUNTIME publish before the shared composition is centralized.
 *
 * <p>Both modes assemble the same backend graph through different entry points: CLASSIC through
 * {@code SimulationManager}, which separates stepping from capturing, and RUNTIME through
 * {@code RuntimeSession}, which couples them. These tests pin the published results, the effect of
 * an operator command on the following tick, the immutability of earlier captures, and the
 * difference between resetting the engine and building a new composition.</p>
 *
 * <p>Nothing here depends on a window, a frame rate or wall-clock time: every tick is advanced
 * explicitly.</p>
 *
 * @author CPZ
 */
class InteractiveCompositionCharacterizationTest {

    /** Shipped configuration: utilization-driven, coupled room air and five integrated rack units. */
    private static final Path SHIPPED = Path.of("data/config/datacenter.json");

    /** Any rack of the shipped layout, used to compare the two telemetry granularities. */
    private static final RackLocation SAMPLE_RACK = new RackLocation("C01", "R01");

    @TempDir
    Path directory;

    /** Integrated rack cooling installed by the shipped configuration. */
    private static final int RACK_COOLING_UNITS = 5;

    /** Rated electrical power of each integrated rack unit, in watts. */
    private static final double RACK_COOLING_UNIT_WATTS = 1_000.0;

    /** Configured initial room air temperature, in degrees Celsius. */
    private static final double INITIAL_ROOM_AIR_CELSIUS = 24.0;

    /** Servers the shipped configuration declares offline. */
    private static final long OFFLINE_SERVERS = 40;

    /** Hottest rack of the shipped configuration during its first ticks. */
    private static final String HOTTEST_RACK = "RackLocation[column=C08, rackCode=RackCode[value=R09]]";

    /**
     * Relative tolerance for the recorded references.
     *
     * <p>The pipeline is single-threaded double arithmetic over a seeded input, so a correct
     * recomposition reproduces these values bit for bit; the margin only absorbs a last-bit
     * difference from reordering an equivalent sum.</p>
     */
    private static final double REFERENCE_TOLERANCE = 1e-12;

    /** One recorded tick of the shipped configuration, observed through CLASSIC. */
    private record Reference(
            int tick, double elapsedSeconds, double averageServerCelsius, double maxServerCelsius,
            double roomAirCelsius, double itPowerWatts, double coolingPowerWatts, double pue,
            double consumedEnergyWh, double hottestRackCelsius, double totalItUtilization, long alertServers) {
    }

    /**
     * Values published by CLASSIC for {@code data/config/datacenter.json} before the extraction.
     *
     * <p>Recorded from the observed behaviour; they are the comparison point for the centralized
     * composition, not a derivation of the formulas under test.</p>
     */
    private static final List<Reference> SHIPPED_REFERENCE = List.of(
            new Reference(1, 60.0, 30.986706994840432, 32.5643706791365, 24.10966424126178,
                    221535.6912841797, 5000.0, 1.0225697266703004, 3692.2615214029947,
                    31.318884703835167, 0.6633715541989242, 52),
            new Reference(2, 120.0, 31.920995835058587, 34.986103329870666, 24.228430572463036,
                    221603.4142150879, 5000.0, 1.022562829267364, 7385.651758321126,
                    32.569192036958654, 0.6636682076664968, 55),
            new Reference(3, 180.0, 32.807678066549684, 37.27410672502298, 24.3578199996425,
                    221513.32153320312, 5000.0, 1.0225720058973995, 11077.540450541179,
                    33.75901718997577, 0.6629453416853438, 54));


    private static Properties properties() throws IOException {
        var properties = new Properties();
        try (var reader = Files.newBufferedReader(Path.of("data/config.properties"))) {
            properties.load(reader);
        }
        return properties;
    }

    @ParameterizedTest(name = "coupled room = {0}")
    @ValueSource(booleans = {false, true})
    void classicAndRuntimePublishTheSameUtilizationDrivenTicks(boolean coupled) throws IOException {
        Path file = CharacterizationScenario.write(directory, "utilization-coupled-" + coupled, root -> {
            root.put("dataInputMode", "UTILIZATION_DRIVEN");
            if (!coupled) {
                root.remove("roomAirTemperature");
                root.remove("rackCooling");
            }
        });
        var definition = new JsonDatacenterConfigLoader().load(file);
        var properties = properties();
        var classic = new SimulationContainer();
        SimulationManager manager = ClassicSimulationFixture.start(classic, file, properties);
        var runtime = new RuntimeSession(definition, properties);

        for (int tick = 1; tick <= 4; tick++) {
            if (tick > 1) {
                classic.engine().step();
                manager.updateSnapshots();
                runtime.step();
            }
            var classicStep = classic.simulationHistory().latest().orElseThrow();
            String context = "coupled=" + coupled + ", tick=" + tick;
            assertEquals(tick, classicStep.tickIndex(), context);
            assertSameStep(runtime.snapshot(), classicStep, context);
            assertEquals(coupled, classicStep.operationalSnapshot().roomAirSnapshot().isPresent(), context);
            assertEquals(coupled, classicStep.rackCoolingSnapshot().isPresent(), context);
            assertTrue(classicStep.coolingSnapshot().isPresent(), context);
        }
        assertEquals(4, classic.simulationHistory().size());
    }

    @ParameterizedTest(name = "temperature granularity {0}")
    @ValueSource(strings = {"RACK", "AISLE"})
    void temperatureDrivenStartupHonoursItsGranularityInBothCompositions(String granularity) throws IOException {
        Path file = CharacterizationScenario.write(directory, "temperature-driven-" + granularity, root -> {
            root.put("dataInputMode", "TEMPERATURE_DRIVEN");
            root.put("temperatureInputGranularity", granularity);
            // Observed telemetry admits neither the coupled room model nor dedicated rack cooling.
            root.remove("roomAirTemperature");
            root.remove("rackCooling");
        });
        var definition = new JsonDatacenterConfigLoader().load(file);
        var properties = properties();
        var classic = new SimulationContainer();
        SimulationManager manager = ClassicSimulationFixture.start(classic, file, properties);
        var runtime = new RuntimeSession(definition, properties);
        // Independent oracle: the source the backend resolves for the configured granularity.
        var configured = new TemperatureInputSourceFactory().create(definition);

        for (int tick = 1; tick <= 3; tick++) {
            if (tick > 1) {
                classic.engine().step();
                manager.updateSnapshots();
                runtime.step();
            }
            var step = classic.simulationHistory().latest().orElseThrow();
            String context = granularity + " tick " + tick;
            assertEquals(tick, step.tickIndex(), context);
            assertSameStep(runtime.snapshot(), step, context);

            var engineTick = classic.engine().currentTick();
            int compared = 0;
            for (var server : step.temperatureSnapshot().servers()) {
                // An operator-offline server keeps its stored temperature; telemetry never reaches it.
                if (server.status() == HardwareStatus.OFFLINE) continue;
                double observed = configured.temperatureCelsius(server.location().rackLocation(), engineTick);
                assertEquals(observed, server.temperatureCelsius(), 0.0,
                        context + " " + server.location() + ": the observed reading must survive the tick");
                compared++;
            }
            assertTrue(compared > 0, context + ": no online server was compared");
            assertTrue(step.operationalSnapshot().roomAirSnapshot().isEmpty(), context);
            assertTrue(step.coupledThermalSnapshot().isEmpty(), context);
            assertTrue(step.coolingSnapshot().isPresent(), context);
        }

        // Both granularities must resolve to different readings, or the configuration would be inert.
        Path opposite = CharacterizationScenario.write(directory, "temperature-driven-opposite-" + granularity, root -> {
            root.put("dataInputMode", "TEMPERATURE_DRIVEN");
            root.put("temperatureInputGranularity", granularity.equals("RACK") ? "AISLE" : "RACK");
            root.remove("roomAirTemperature");
            root.remove("rackCooling");
        });
        var alternative = new TemperatureInputSourceFactory()
                .create(new JsonDatacenterConfigLoader().load(opposite));
        var sampleTick = new SimulationTick(1, Duration.ofMinutes(1), Duration.ofMinutes(1));
        assertNotEquals(configured.temperatureCelsius(SAMPLE_RACK, sampleTick),
                alternative.temperatureCelsius(SAMPLE_RACK, sampleTick),
                granularity + ": the two granularities must not produce the same reading");
    }

    @Test
    void classicCoolingCommandReachesTheNextTickAndLeavesEarlierCapturesUntouched() throws IOException {
        var classic = new SimulationContainer();
        SimulationManager manager = ClassicSimulationFixture.start(classic, SHIPPED, properties());
        DatacenterSimulationStepSnapshot first = classic.simulationHistory().latest().orElseThrow();
        List<String> roomUnits = classic.coolingSystem().configuration().units().stream()
                .map(unit -> unit.code()).toList();
        assertFalse(roomUnits.isEmpty());
        assertTrue(first.coolingSnapshot().orElseThrow().units().stream().noneMatch(CoolingUnitSnapshot::enabled),
                "the shipped configuration starts with room cooling off");
        double rackOnlyCoolingWatts = first.operationalSnapshot().coolingPowerWatts();

        roomUnits.forEach(code -> classic.coolingSystem().setEnabled(code, true));
        assertSame(first, classic.simulationHistory().latest().orElseThrow(), "a command never records a tick");
        assertEquals(1, first.tickIndex());
        assertTrue(first.coolingSnapshot().orElseThrow().units().stream().noneMatch(CoolingUnitSnapshot::enabled),
                "the recorded capture keeps the state of its own tick");
        assertSame(first.coolingSnapshot().orElseThrow(), classic.coolingSnapshot(),
                "the published capture is not rebuilt while paused");

        classic.engine().step();
        manager.updateSnapshots();
        DatacenterSimulationStepSnapshot second = classic.simulationHistory().latest().orElseThrow();
        assertEquals(2, second.tickIndex());
        assertTrue(second.coolingSnapshot().orElseThrow().units().stream().allMatch(CoolingUnitSnapshot::enabled));
        double roomElectricalWatts = second.coolingSnapshot().orElseThrow().units().stream()
                .mapToDouble(CoolingUnitSnapshot::currentElectricalPowerWatts).sum();
        assertTrue(roomElectricalWatts > 0);
        assertEquals(rackOnlyCoolingWatts + roomElectricalWatts,
                second.operationalSnapshot().coolingPowerWatts(), 1e-6);
        assertTrue(first.coolingSnapshot().orElseThrow().units().stream().noneMatch(CoolingUnitSnapshot::enabled),
                "the earlier capture stays immutable after the following tick");
    }

    @Test
    void engineResetRepeatsTheFirstTickWhileANewCompositionRebuildsIt() throws IOException {
        var properties = properties();
        var classic = new SimulationContainer();
        SimulationManager manager = ClassicSimulationFixture.start(classic, SHIPPED, properties);
        DatacenterSimulationStepSnapshot original = classic.simulationHistory().latest().orElseThrow();
        var datacenter = classic.datacenter();
        for (int tick = 0; tick < 2; tick++) {
            classic.engine().step();
            manager.updateSnapshots();
        }
        assertEquals(3, classic.simulationHistory().size());

        classic.engine().reset();
        classic.simulationHistoryRecorder().clear();
        assertTrue(classic.simulationHistory().isEmpty());
        manager.initializeInitialSimulationState();
        manager.updateSnapshots();
        DatacenterSimulationStepSnapshot replayed = classic.simulationHistory().latest().orElseThrow();
        assertSameStep(original, replayed, "engine reset replays the first tick");
        assertSame(datacenter, classic.datacenter(), "a reset keeps the composed model");

        var definition = new JsonDatacenterConfigLoader().load(SHIPPED);
        var fresh = new RuntimeSession(definition, properties);
        assertSameStep(original, fresh.snapshot(), "a new composition reproduces the same first tick");
        fresh.step();
        assertEquals(1, replayed.tickIndex(), "advancing another composition never moves this one");
        assertSame(replayed, classic.simulationHistory().latest().orElseThrow());
    }

    @Test
    void temperatureDrivenWithCoupledRoomIsRejectedByBothCompositions() throws IOException {
        Path file = CharacterizationScenario.write(directory, "temperature-driven-coupled", root -> {
            root.put("dataInputMode", "TEMPERATURE_DRIVEN");
            // Dedicated rack cooling is rejected earlier, when the model is built.
            root.remove("rackCooling");
        });
        var definition = new JsonDatacenterConfigLoader().load(file);
        var properties = properties();
        var classic = assertThrows(IllegalArgumentException.class,
                () -> ClassicSimulationFixture.start(new SimulationContainer(), file, properties));
        var runtime = assertThrows(IllegalArgumentException.class, () -> new RuntimeSession(definition, properties));
        assertEquals(classic.getMessage(), runtime.getMessage(), "both compositions reject it on the same route");
        assertTrue(classic.getMessage().contains("TEMPERATURE_DRIVEN"), classic.getMessage());
    }

    @Test
    void propertyHealthThresholdsReachBothCompositions() throws IOException {
        var definition = new JsonDatacenterConfigLoader().load(SHIPPED);
        // The shipped datacenter declares no health block, so backend defaults would apply instead
        // of the properties file if either composition resolved the thresholds from the definition.
        assertNull(definition.health(), "the thresholds under test can only come from the properties file");

        HealthSnapshot shipped = healthOf(definition, properties());
        assertEquals(SHIPPED_REFERENCE.getFirst().alertServers(), shipped.alertServerCount(), "shipped thresholds");
        assertEquals(0, shipped.countByReason(ServerAlertReason.HIGH_TEMPERATURE),
                "no server is near the shipped 80 °C threshold on the first tick");

        var hotter = properties();
        hotter.setProperty("simulation.health.temperature.alert-threshold-celsius", "25.0");
        hotter.setProperty("simulation.health.temperature.recovery-threshold-celsius", "20.0");
        hotter.setProperty("simulation.health.temperature.critical-alert-threshold-celsius", "28.0");
        hotter.setProperty("simulation.health.temperature.critical-recovery-threshold-celsius", "26.0");
        HealthSnapshot lowered = healthOf(definition, hotter);
        assertTrue(lowered.countByReason(ServerAlertReason.HIGH_TEMPERATURE) > 0,
                "a 25 °C threshold must flag servers the backend defaults would not");
        assertEquals(shipped.countByReason(ServerAlertReason.HIGH_UTILIZATION),
                lowered.countByReason(ServerAlertReason.HIGH_UTILIZATION),
                "only the temperature axis moved");

        var busier = properties();
        busier.setProperty("simulation.health.utilization.alert-threshold", "0.20");
        busier.setProperty("simulation.health.utilization.recovery-threshold", "0.10");
        HealthSnapshot sensitive = healthOf(definition, busier);
        assertTrue(sensitive.countByReason(ServerAlertReason.HIGH_UTILIZATION)
                        > shipped.countByReason(ServerAlertReason.HIGH_UTILIZATION),
                "a 0.20 threshold must flag servers the shipped 0.90 one would not");
        assertEquals(0, sensitive.countByReason(ServerAlertReason.HIGH_TEMPERATURE), "only the utilization axis moved");
    }

    /**
     * Starts both compositions with the same properties and returns the health capture they agree on.
     *
     * <p>Comparing the whole step keeps CLASSIC and RUNTIME parity under test for every threshold
     * set, not only for the shipped one.</p>
     */
    private static HealthSnapshot healthOf(DatacenterDefinition definition, Properties properties) {
        var classic = new SimulationContainer();
        ClassicSimulationFixture.start(classic, SHIPPED, properties);
        var runtime = new RuntimeSession(definition, properties);
        var classicStep = classic.simulationHistory().latest().orElseThrow();
        assertSameStep(runtime.snapshot(), classicStep, "health thresholds "
                + properties.getProperty("simulation.health.utilization.alert-threshold") + " / "
                + properties.getProperty("simulation.health.temperature.alert-threshold-celsius"));
        return classicStep.healthSnapshot();
    }

    @Test
    void shippedConfigurationKeepsItsRecordedFirstTicks() throws IOException {
        var classic = new SimulationContainer();
        SimulationManager manager = ClassicSimulationFixture.start(classic, SHIPPED, properties());
        double previousEnergyWh = 0.0;
        for (Reference reference : SHIPPED_REFERENCE) {
            if (reference.tick() > 1) {
                classic.engine().step();
                manager.updateSnapshots();
            }
            var step = classic.simulationHistory().latest().orElseThrow();
            var room = step.operationalSnapshot();
            String context = "shipped tick " + reference.tick();

            assertEquals(reference.tick(), step.tickIndex(), context);
            assertEquals(reference.elapsedSeconds(), step.elapsedSeconds(), 0.0, context);
            assertClose(reference.averageServerCelsius(), room.averageOnlineServerTemperatureCelsius(), context + " avg server");
            assertClose(reference.maxServerCelsius(), step.temperatureSnapshot().maxTemperatureCelsius(), context + " max server");
            assertClose(reference.roomAirCelsius(), room.roomAirTemperatureCelsius(), context + " room air");
            assertClose(reference.itPowerWatts(), room.currentItPowerWatts(), context + " IT power");
            assertClose(reference.coolingPowerWatts(), room.coolingPowerWatts(), context + " cooling power");
            assertClose(reference.pue(), room.pue(), context + " PUE");
            assertClose(reference.consumedEnergyWh(), step.energySnapshot().consumedEnergyWh(), context + " energy");
            assertClose(reference.hottestRackCelsius(), room.hottestRackAverageTemperatureCelsius(), context + " hottest rack");
            assertClose(reference.totalItUtilization(), room.totalItUtilization(), context + " utilization");
            assertEquals(reference.alertServers(), step.healthSnapshot().alertServerCount(), context + " alerts");
            assertEquals(HOTTEST_RACK, room.hottestRackLocation().orElseThrow().toString(), context + " hottest rack location");
            assertEquals(OFFLINE_SERVERS, step.energySnapshot().servers().stream()
                    .filter(server -> server.status() == HardwareStatus.OFFLINE).count(), context + " offline");
            assertTrue(step.coolingSnapshot().isPresent(), context);
            assertTrue(room.roomAirSnapshot().isPresent(), context);
            assertTrue(step.rackCoolingSnapshot().isPresent(), context);
            assertTrue(step.facilityEnergySnapshot().isPresent(), context);

            // Independent checks of the published aggregates, not reusing the path that produced them.
            assertClose(RACK_COOLING_UNITS * RACK_COOLING_UNIT_WATTS, room.coolingPowerWatts(),
                    context + " cooling power equals the configured integrated units");
            assertClose((room.currentItPowerWatts() + room.coolingPowerWatts()) / room.currentItPowerWatts(),
                    room.pue(), context + " PUE from published power");
            assertClose(previousEnergyWh + room.currentItPowerWatts() / 60.0, step.energySnapshot().consumedEnergyWh(),
                    context + " ledger integrates the IT power published for this tick");
            assertTrue(room.roomAirTemperatureCelsius() > INITIAL_ROOM_AIR_CELSIUS, context + " room air rises");
            assertTrue(room.roomAirTemperatureCelsius() < room.averageOnlineServerTemperatureCelsius(),
                    context + " room air stays below the server average");
            previousEnergyWh = step.energySnapshot().consumedEnergyWh();
        }
    }

    private static void assertClose(double expected, double actual, String context) {
        assertEquals(expected, actual, Math.abs(expected) * REFERENCE_TOLERANCE + REFERENCE_TOLERANCE, context);
    }

    private static void assertSameStep(
            DatacenterSimulationStepSnapshot expected, DatacenterSimulationStepSnapshot actual, String context) {
        assertEquals(expected.tickIndex(), actual.tickIndex(), context + ": tick");
        assertEquals(expected.elapsedSeconds(), actual.elapsedSeconds(), 0.0, context + ": elapsed seconds");
        assertEquals(expected.energySnapshot(), actual.energySnapshot(), context + ": energy");
        assertEquals(expected.temperatureSnapshot(), actual.temperatureSnapshot(), context + ": temperature");
        assertEquals(expected.healthSnapshot(), actual.healthSnapshot(), context + ": health");
        assertEquals(expected.coolingSnapshot(), actual.coolingSnapshot(), context + ": cooling");
        assertEquals(expected.coupledThermalSnapshot(), actual.coupledThermalSnapshot(), context + ": coupled thermal");
        assertEquals(expected.operationalSnapshot(), actual.operationalSnapshot(), context + ": operational");
    }
}
