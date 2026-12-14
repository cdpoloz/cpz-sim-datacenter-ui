package com.cpz.sim.datacenter.ui.simulation;

import com.cpz.sim.datacenter.config.validation.DatacenterConfigValidationException;
import com.cpz.sim.datacenter.factory.CoolingConfigurationFactory;
import com.cpz.sim.datacenter.factory.CoupledRoomTemperatureSystemFactory;
import com.cpz.sim.datacenter.factory.DatacenterFactory;
import com.cpz.sim.datacenter.factory.DatacenterInputPipelineFactory;
import com.cpz.sim.datacenter.factory.DatacenterSimulationCompositionFactory;
import com.cpz.sim.datacenter.factory.TemperatureSystemOptionsFactory;
import com.cpz.sim.datacenter.health.ServerHealthOptions;
import com.cpz.sim.datacenter.history.DatacenterSimulationStepSnapshot;
import com.cpz.sim.datacenter.input.DatacenterDataInputMode;
import com.cpz.sim.datacenter.input.PowerInputGranularity;
import com.cpz.sim.datacenter.snapshot.CoolingUnitSnapshot;
import com.cpz.sim.datacenter.snapshot.ServerEnergySnapshot;
import com.cpz.sim.datacenter.system.CoolingSystem;
import com.cpz.sim.datacenter.system.TemperatureSystem;
import com.cpz.sim.datacenter.temperature.CoolingSnapshotTemperatureReferenceProvider;
import com.cpz.sim.datacenter.temperature.SimpleServerTemperatureModel;
import com.cpz.sim.datacenter.ui.simulation.TickStageProbe.StageEffects;
import com.cpz.sim.datacenter.workload.ConstantWorkloadSource;
import com.cpz.sim.foundation.engine.SimulationEngine;
import com.cpz.sim.foundation.time.SimulationClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Characterizes how the UI composes one simulation tick before that composition is centralized.
 *
 * <p>Stages are identified by the state they change, not by their class, so these traces remain
 * comparable after the extraction. The recorded sequences are the observed behaviour of the
 * shipped configuration; the relative-order assertions are derived independently from the
 * documented causal contract (input precedes cooling, cooling precedes the thermal update in the
 * uncoupled route, health reads the completed tick, energy closes it).</p>
 *
 * @author CPZ
 */
class TickCompositionCharacterizationTest {

    /** Above the configured throttling threshold and below the shutdown threshold of the demo. */
    private static final double THROTTLING_CELSIUS = 95.0;

    /** One simulated minute expressed in hours, used to check the energy ledger independently. */
    private static final double TICK_HOURS = 1.0 / 60.0;

    @TempDir
    Path directory;

    static List<CharacterizationScenario> admitted() {
        return CharacterizationScenario.admitted();
    }

    static List<CharacterizationScenario> resetScenarios() {
        return List.of(
                CharacterizationScenario.named("UTILIZATION-legacy-SERVER-unprotected"),
                CharacterizationScenario.named("UTILIZATION-coupled-RACK-protected"),
                CharacterizationScenario.named("POWER-coupled-SERVER-unprotected"),
                CharacterizationScenario.named("TEMPERATURE-legacy-AISLE-unprotected"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("admitted")
    void admittedCompositionsRunOneOrderedStageSequencePerTick(CharacterizationScenario scenario) throws IOException {
        var harness = scenario.harness(directory);
        var probe = harness.engine();
        assertEquals(scenario.expectedSystemCount(), probe.systemCount(), scenario.id());
        assertTrue(harness.composition().coolingSnapshot().isEmpty(), "no cooling capture exists before the first tick");
        assertTrue(harness.composition().coupledThermalSnapshot().isEmpty(), "no thermal capture exists before the first tick");

        if (scenario.thermalProtection()) harness.primeTemperatures(THROTTLING_CELSIUS);
        harness.primeHealthStage();
        DatacenterSimulationStepSnapshot first = harness.step();
        String context = scenario.id() + " " + probe.registeredTypeNames();
        System.out.println("F05a stage trace " + context + " -> " + probe.lastTickStages());

        assertEquals(scenario.expectedStages(), probe.lastTickStages(), context);
        int temperatureStage = probe.singlePositionWhere(StageEffects::serverTemperature, "writes server temperatures");
        int coolingStage = probe.singlePositionWhere(StageEffects::coolingCapture, "captures cooling");
        int statusStage = probe.singlePositionWhere(StageEffects::hardwareStatus, "publishes hardware status");
        int energyStage = probe.singlePositionWhere(StageEffects::accumulatedEnergy, "accumulates energy");
        int lastInputStage = probe.lastTickEffects().stream().filter(StageEffects::input)
                .mapToInt(StageEffects::position).max().orElseThrow();

        assertTrue(lastInputStage < coolingStage, context + ": cooling must observe the published input");
        if (scenario.roomAirModel())
            assertEquals(temperatureStage, coolingStage, context + ": the coupled owner captures its own cooling");
        else if (scenario.dataInputMode() == DatacenterDataInputMode.TEMPERATURE_DRIVEN)
            assertEquals(lastInputStage, temperatureStage, context + ": observed telemetry is the only thermal writer");
        else
            assertTrue(coolingStage < temperatureStage, context + ": the coordinator runs between input and the update");
        assertTrue(temperatureStage < statusStage, context + ": health reads the completed thermal state");
        assertTrue(statusStage < energyStage, context + ": energy closes the tick");
        assertEquals(probe.lastTickEffects().size() - 1, energyStage, context + ": energy is the last stage");

        assertTrue(first.coolingSnapshot().isPresent(), context);
        assertEquals(scenario.roomAirModel(), first.operationalSnapshot().roomAirSnapshot().isPresent(), context);
        assertEquals(scenario.roomAirModel(), first.rackCoolingSnapshot().isPresent(), context);
        assertEquals(scenario.roomAirModel(), first.coupledThermalSnapshot().isPresent(), context);
        assertEquals(!scenario.roomAirModel(),
                Double.isNaN(first.operationalSnapshot().roomAirTemperatureCelsius()), context);
        assertEquals(1, first.tickIndex(), context);
        assertEquals(60.0, first.elapsedSeconds(), 0.0, context);
        assertEnergyLedgerMatchesPublishedPower(first, 1, context);

        harness.primeHealthStage();
        DatacenterSimulationStepSnapshot second = harness.step();
        assertEquals(2, second.tickIndex(), context);
        assertEquals(temperatureStage, probe.singlePositionWhere(StageEffects::serverTemperature, "writes temperatures"), context);
        assertEquals(coolingStage, probe.singlePositionWhere(StageEffects::coolingCapture, "captures cooling"), context);
        assertEquals(statusStage, probe.singlePositionWhere(StageEffects::hardwareStatus, "publishes status"), context);
        assertEquals(energyStage, probe.singlePositionWhere(StageEffects::accumulatedEnergy, "accumulates energy"), context);
        assertEnergyLedgerMatchesPublishedPower(second, 2, context);
        assertNotSame(first.coolingSnapshot().orElseThrow(), second.coolingSnapshot().orElseThrow(), context);
        assertEquals(2, harness.recorder().history().size(), context);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("resetScenarios")
    void engineResetReplaysTheFirstTickWithTheSameObservables(CharacterizationScenario scenario) throws IOException {
        var harness = scenario.harness(directory);
        if (scenario.thermalProtection()) harness.primeTemperatures(THROTTLING_CELSIUS);
        harness.primeHealthStage();
        DatacenterSimulationStepSnapshot original = harness.step();
        harness.primeHealthStage();
        harness.step();

        harness.engine().reset();
        assertEquals(java.util.stream.IntStream.range(0, scenario.expectedSystemCount()).boxed().toList(),
                harness.engine().lastResetOrder(), scenario.id() + ": reset follows the registration order");
        harness.recorder().clear();
        assertTrue(harness.composition().coolingSnapshot().isEmpty(), scenario.id() + ": reset clears the cooling capture");
        assertTrue(harness.composition().coupledThermalSnapshot().isEmpty(), scenario.id() + ": reset clears the thermal capture");

        if (scenario.thermalProtection()) harness.primeTemperatures(THROTTLING_CELSIUS);
        harness.primeHealthStage();
        DatacenterSimulationStepSnapshot replayed = harness.step();
        assertEquals(scenario.expectedStages(), harness.engine().lastTickStages(), scenario.id());
        assertSameObservables(original, replayed, scenario.id() + ": replayed first tick");
    }

    @Test
    void utilizationDrivenIgnoresThePowerInputGranularity() throws IOException {
        var server = CharacterizationScenario.named("UTILIZATION-legacy-SERVER-unprotected");
        var rack = CharacterizationScenario.named("UTILIZATION-legacy-RACK-unprotected");
        var byServer = server.harness(directory);
        var byRack = rack.harness(directory);
        for (int tick = 1; tick <= 3; tick++) {
            byServer.primeHealthStage();
            byRack.primeHealthStage();
            assertSameObservables(byServer.step(), byRack.step(), "utilization-driven tick " + tick);
        }
    }

    @Test
    void coupledRouteReadsTheRoomControlsItReceivedAndCapturesCoolingOnce() throws IOException {
        var scenario = CharacterizationScenario.named("POWER-coupled-SERVER-unprotected");
        var operated = scenario.harness(directory);
        var untouched = scenario.harness(directory);
        List<String> roomUnits = operated.cooling().configuration().units().stream()
                .map(unit -> unit.code()).toList();
        assertFalse(roomUnits.isEmpty());

        operated.primeHealthStage();
        untouched.primeHealthStage();
        DatacenterSimulationStepSnapshot before = operated.step();
        DatacenterSimulationStepSnapshot reference = untouched.step();
        // The checked-in configuration starts with every room unit off and five integrated units on.
        assertTrue(before.coolingSnapshot().orElseThrow().units().stream().noneMatch(CoolingUnitSnapshot::enabled));
        double rackOnlyCoolingWatts = before.operationalSnapshot().coolingPowerWatts();
        assertEquals(5_000.0, rackOnlyCoolingWatts, 1e-9, "five integrated units of 1 kW");
        assertEquals(reference.operationalSnapshot().roomAirTemperatureCelsius(),
                before.operationalSnapshot().roomAirTemperatureCelsius(), 0.0, "both compositions start identical");

        roomUnits.forEach(code -> operated.cooling().setEnabled(code, true));
        assertTrue(before.coolingSnapshot().orElseThrow().units().stream().noneMatch(CoolingUnitSnapshot::enabled),
                "an operator command never rewrites an earlier capture");

        operated.primeHealthStage();
        untouched.primeHealthStage();
        DatacenterSimulationStepSnapshot after = operated.step();
        DatacenterSimulationStepSnapshot stillOff = untouched.step();
        assertTrue(after.coolingSnapshot().orElseThrow().units().stream().allMatch(CoolingUnitSnapshot::enabled),
                "the coupled owner reads the controls it was given");
        double roomElectricalWatts = after.coolingSnapshot().orElseThrow().units().stream()
                .mapToDouble(CoolingUnitSnapshot::currentElectricalPowerWatts).sum();
        assertTrue(roomElectricalWatts > 0, "enabled room units report electrical load");
        assertEquals(rackOnlyCoolingWatts + roomElectricalWatts,
                after.operationalSnapshot().coolingPowerWatts(), 1e-6, "room and rack load are added once");
        assertTrue(after.operationalSnapshot().roomAirTemperatureCelsius()
                        < stillOff.operationalSnapshot().roomAirTemperatureCelsius(),
                "the change reaches the thermal solution on the tick after the command");
        assertEquals(1, operated.engine().lastTickEffects().stream().filter(StageEffects::coolingCapture).count(),
                "cooling is produced by a single stage, never twice per tick");
        assertEquals(operated.engine().singlePositionWhere(StageEffects::serverTemperature, "writes temperatures"),
                operated.engine().singlePositionWhere(StageEffects::coolingCapture, "captures cooling"));
    }

    @Test
    void registeringTheCompositionNeitherAdvancesTheClockNorInventsACapture() throws IOException {
        var scenario = CharacterizationScenario.named("UTILIZATION-coupled-SERVER-unprotected");
        var harness = scenario.harness(directory);
        assertEquals(0, harness.engine().currentTick().index(), "registration never advances the clock");
        assertEquals(0.0, harness.engine().currentTick().elapsedSeconds(), 0.0);
        assertEquals(scenario.expectedSystemCount(), harness.engine().systemCount(), "registered once, in tick order");
        assertTrue(harness.composition().coolingSnapshot().isEmpty());
        assertTrue(harness.composition().coupledThermalSnapshot().isEmpty());
        assertTrue(harness.recorder().history().isEmpty(), "capturing history stays the consumer's decision");

        harness.primeHealthStage();
        assertEquals(1, harness.step().tickIndex(), "the first step is the consumer's");
    }

    @Test
    void aDefinitionWithoutCoolingIsRejectedWhenTheCompositionIsRegistered() throws IOException {
        var definition = CharacterizationScenario.load(directory, "without-cooling", root -> {
            // Dedicated rack cooling and the room-air model both depend on the room cooling block.
            root.remove("rackCooling");
            root.remove("roomAirTemperature");
            root.remove("cooling");
        });
        var datacenter = new DatacenterFactory().create(definition);
        var engine = new SimulationEngine(new SimulationClock(CharacterizationScenario.tickDuration()));
        var rejected = assertThrows(IllegalArgumentException.class,
                () -> new DatacenterSimulationCompositionFactory().register(engine, definition, datacenter,
                        new ConstantWorkloadSource(0.5), null, ServerHealthOptions.defaults()));
        assertTrue(rejected.getMessage().contains("cooling configuration"), rejected.getMessage());
        assertEquals(0, engine.systemCount(), "a rejected configuration leaves the engine untouched");
    }

    @Test
    void temperatureDrivenRejectsTheCoupledRoomOnItsOwnRoute() throws IOException {
        var definition = CharacterizationScenario.load(directory, "temperature-driven-coupled", root -> {
            root.put("dataInputMode", "TEMPERATURE_DRIVEN");
            // Dedicated rack cooling is rejected earlier, when the model is built.
            root.remove("rackCooling");
        });
        var datacenter = new DatacenterFactory().create(definition);
        var options = new TemperatureSystemOptionsFactory().create(definition);
        var cooling = new CoolingSystem(new CoolingConfigurationFactory().create(definition, datacenter).orElseThrow());
        var temperatures = new TemperatureSystem(datacenter, options, new SimpleServerTemperatureModel());

        var rejected = assertThrows(IllegalArgumentException.class, () -> new CoupledRoomTemperatureSystemFactory()
                .create(definition, datacenter, temperatures, Optional.of(cooling)));
        assertTrue(rejected.getMessage().contains("TEMPERATURE_DRIVEN"), rejected.getMessage());

        // Any scenario assembles the same UI composition; the definition decides the route.
        var scenario = CharacterizationScenario.named("TEMPERATURE-legacy-RACK-protected");
        var fromPipeline = assertThrows(IllegalArgumentException.class, () -> scenario.harness(definition));
        assertEquals(rejected.getMessage(), fromPipeline.getMessage(),
                "the UI pipeline rejects the combination through the coupled factory");
    }

    @Test
    void temperatureDrivenRejectsDedicatedRackCoolingWhenTheModelIsBuilt() throws IOException {
        var definition = CharacterizationScenario.load(directory, "temperature-driven-rack-cooling",
                root -> root.put("dataInputMode", "TEMPERATURE_DRIVEN"));
        // Reading the file succeeds; both interactive modes build the model before any system.
        var rejected = assertThrows(DatacenterConfigValidationException.class,
                () -> new DatacenterFactory().create(definition));
        assertTrue(rejected.getMessage().contains("rackCooling does not support TEMPERATURE_DRIVEN"),
                rejected.getMessage());
    }

    @Test
    void theInputFactoryAloneStillLacksTheCoolingCaptureTheCompositionInterleaves() throws IOException {
        var scenario = CharacterizationScenario.named("UTILIZATION-legacy-SERVER-unprotected");
        var definition = scenario.definition(directory);
        var datacenter = new DatacenterFactory().create(definition);
        var options = new TemperatureSystemOptionsFactory().create(definition);
        var cooling = new CoolingSystem(new CoolingConfigurationFactory().create(definition, datacenter).orElseThrow());
        var reference = new CoolingSnapshotTemperatureReferenceProvider(cooling.configuration());
        var temperatures = new TemperatureSystem(datacenter, options, new SimpleServerTemperatureModel(), reference);
        var inputOnly = new TickStageProbe(new SimulationClock(CharacterizationScenario.tickDuration()), datacenter);
        inputOnly.observeTemperatures(temperatures);
        new DatacenterInputPipelineFactory().registerInputSystems(inputOnly, definition, datacenter, temperatures,
                options, new ConstantWorkloadSource(0.5), null);

        assertEquals(3, inputOnly.systemCount(), "the input factory alone registers input and the thermal update only");
        var failure = assertThrows(IllegalStateException.class, inputOnly::step,
                "the thermal update has no cooling capture to read its reference temperature from");
        assertTrue(failure.getMessage().contains("cooling snapshot"), failure.getMessage());

        var composed = scenario.harness(definition);
        composed.primeHealthStage();
        assertDoesNotThrow(composed::step, "the composition interleaves the cooling stage before the thermal update");
        assertEquals(List.of("utilization", "power", "cooling", "temperature", "status", "energy"),
                composed.engine().lastTickStages());
        assertTrue(composed.composition().coolingSnapshot().isPresent(),
                "the interleaved stage publishes the capture the thermal update consumed");
    }

    @ParameterizedTest(name = "granularity {0}")
    @ValueSource(strings = {"SERVER", "RACK"})
    void powerDrivenPublishesTheConfiguredGranularityThroughTheSameStages(String granularity) throws IOException {
        var scenario = CharacterizationScenario.named("POWER-legacy-SERVER-unprotected")
                .withPowerInputGranularity(PowerInputGranularity.valueOf(granularity));
        var harness = scenario.harness(directory);
        harness.primeHealthStage();
        var first = harness.step();
        assertEquals(scenario.expectedStages(), harness.engine().lastTickStages(), granularity);
        assertEquals(scenario.expectedSystemCount(), harness.engine().systemCount(), granularity);
        assertTrue(first.energySnapshot().totalItPowerWatts() > 0, granularity);
        assertEnergyLedgerMatchesPublishedPower(first, 1, "power-driven " + granularity);
    }

    /**
     * Checks the accumulated ledger against the published per-server power of the same ticks.
     *
     * <p>The ledger is produced by the energy stage; the comparison value is rebuilt from the
     * per-server power each capture publishes, so the expectation does not reuse the ledger.</p>
     */
    private static void assertEnergyLedgerMatchesPublishedPower(
            DatacenterSimulationStepSnapshot snapshot, int expectedTick, String context) {
        assertEquals(expectedTick, snapshot.energySnapshot().tickIndex(), context);
        double published = snapshot.energySnapshot().servers().stream()
                .mapToDouble(ServerEnergySnapshot::currentPowerWatts).sum();
        // The ledger integrates one simulated minute per tick; earlier ticks are not observable here.
        double atLeast = published * TICK_HOURS;
        assertTrue(snapshot.energySnapshot().consumedEnergyWh() >= atLeast - atLeast * 1e-9,
                context + ": ledger " + snapshot.energySnapshot().consumedEnergyWh() + " < last tick " + atLeast);
        if (expectedTick == 1)
            assertEquals(atLeast, snapshot.energySnapshot().consumedEnergyWh(), atLeast * 1e-9 + 1e-9, context);
    }

    private static void assertSameObservables(
            DatacenterSimulationStepSnapshot expected, DatacenterSimulationStepSnapshot actual, String context) {
        assertEquals(expected.tickIndex(), actual.tickIndex(), context + ": tick");
        assertEquals(expected.elapsedSeconds(), actual.elapsedSeconds(), 0.0, context + ": elapsed seconds");
        assertEquals(expected.energySnapshot(), actual.energySnapshot(), context + ": energy");
        assertEquals(expected.temperatureSnapshot(), actual.temperatureSnapshot(), context + ": temperature");
        assertEquals(expected.healthSnapshot(), actual.healthSnapshot(), context + ": health");
        assertEquals(expected.coolingSnapshot(), actual.coolingSnapshot(), context + ": cooling");
        assertEquals(expected.operationalSnapshot(), actual.operationalSnapshot(), context + ": operational");
        assertEquals(expected.coupledThermalSnapshot(), actual.coupledThermalSnapshot(), context + ": coupled thermal");
    }
}
