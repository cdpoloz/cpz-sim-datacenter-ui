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
import com.cpz.sim.datacenter.snapshot.EnergyConsumptionSnapshot;
import com.cpz.sim.datacenter.snapshot.ServerEnergySnapshot;
import com.cpz.sim.datacenter.system.CoolingSystem;
import com.cpz.sim.datacenter.system.TemperatureSystem;
import com.cpz.sim.datacenter.temperature.CoolingSnapshotTemperatureReferenceProvider;
import com.cpz.sim.datacenter.temperature.SimpleServerTemperatureModel;
import com.cpz.sim.datacenter.ui.simulation.TickStageProbe.StageEffects;
import com.cpz.sim.datacenter.workload.ConstantWorkloadSource;
import com.cpz.sim.foundation.engine.SimulationEngine;
import com.cpz.sim.foundation.time.SimulationClock;
import com.cpz.sim.foundation.time.SimulationTick;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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

    /**
     * Absolute slack of the energy comparisons, in watt-hours.
     *
     * <p>The ledger adds {@code sum(float power) * seconds / 3600} in double precision and the
     * expectation repeats that arithmetic over the same published values in the same order, so the
     * only difference is double rounding, around 1e-16 relative. This floor keeps the comparison
     * meaningful when the expected increment is zero or near it, where a relative slack vanishes:
     * 1e-9 Wh is 3.6 microjoules, far below any real double counting.</p>
     */
    private static final double ENERGY_ABSOLUTE_TOLERANCE_WH = 1e-9;

    /**
     * Relative slack of the energy comparisons.
     *
     * <p>Applied to the magnitude being compared, so the accumulated ledger keeps the same margin
     * as it grows. Seven orders of magnitude above the rounding actually observed, and far below
     * the smallest error a miscounted tick would produce.</p>
     */
    private static final double ENERGY_RELATIVE_TOLERANCE = 1e-9;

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
        var ledger = new EnergyLedgerCheck(context);
        ledger.verify(first, probe.currentTick(), 1);

        harness.primeHealthStage();
        DatacenterSimulationStepSnapshot second = harness.step();
        assertEquals(2, second.tickIndex(), context);
        assertEquals(temperatureStage, probe.singlePositionWhere(StageEffects::serverTemperature, "writes temperatures"), context);
        assertEquals(coolingStage, probe.singlePositionWhere(StageEffects::coolingCapture, "captures cooling"), context);
        assertEquals(statusStage, probe.singlePositionWhere(StageEffects::hardwareStatus, "publishes status"), context);
        assertEquals(energyStage, probe.singlePositionWhere(StageEffects::accumulatedEnergy, "accumulates energy"), context);
        ledger.verify(second, probe.currentTick(), 2);
        assertNotSame(first.coolingSnapshot().orElseThrow(), second.coolingSnapshot().orElseThrow(), context);
        assertEquals(2, harness.recorder().history().size(), context);
        assertTrue(ledger.expectedAccumulatedWh() > 0.0, context + ": " + ledger.trace());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("resetScenarios")
    void engineResetReplaysTheFirstTicksWithTheSameObservablesAndLedger(CharacterizationScenario scenario)
            throws IOException {
        var harness = scenario.harness(directory);
        var ledger = new EnergyLedgerCheck(scenario.id());
        if (scenario.thermalProtection()) harness.primeTemperatures(THROTTLING_CELSIUS);
        harness.primeHealthStage();
        DatacenterSimulationStepSnapshot originalFirst = harness.step();
        ledger.verify(originalFirst, harness.engine().currentTick(), 1);
        harness.primeHealthStage();
        DatacenterSimulationStepSnapshot originalSecond = harness.step();
        ledger.verify(originalSecond, harness.engine().currentTick(), 2);
        double originalAccumulatedWh = ledger.expectedAccumulatedWh();
        assertTrue(originalAccumulatedWh > 0.0, scenario.id() + ": the original run must consume energy");

        harness.engine().reset();
        assertEquals(java.util.stream.IntStream.range(0, scenario.expectedSystemCount()).boxed().toList(),
                harness.engine().lastResetOrder(), scenario.id() + ": reset follows the registration order");
        harness.recorder().clear();
        assertTrue(harness.composition().coolingSnapshot().isEmpty(), scenario.id() + ": reset clears the cooling capture");
        assertTrue(harness.composition().coupledThermalSnapshot().isEmpty(), scenario.id() + ": reset clears the thermal capture");
        assertEquals(0.0, harness.composition().energySystem().getConsumedEnergyWh(), 0.0,
                scenario.id() + ": reset returns the energy ledger to zero");
        ledger.restart();

        if (scenario.thermalProtection()) harness.primeTemperatures(THROTTLING_CELSIUS);
        harness.primeHealthStage();
        DatacenterSimulationStepSnapshot replayedFirst = harness.step();
        assertEquals(scenario.expectedStages(), harness.engine().lastTickStages(), scenario.id());
        ledger.verify(replayedFirst, harness.engine().currentTick(), 1);
        harness.primeHealthStage();
        DatacenterSimulationStepSnapshot replayedSecond = harness.step();
        ledger.verify(replayedSecond, harness.engine().currentTick(), 2);

        assertSameObservables(originalFirst, replayedFirst, scenario.id() + ": replayed first tick");
        assertSameObservables(originalSecond, replayedSecond, scenario.id() + ": replayed second tick");
        assertEquals(originalAccumulatedWh, ledger.expectedAccumulatedWh(), energyTolerance(originalAccumulatedWh),
                scenario.id() + ": accumulated energy after reset " + ledger.trace());
    }

    @Test
    void doublingTheSecondTickEnergyPassedTheRemovedBoundAndIsNowDetected() throws IOException {
        var scenario = CharacterizationScenario.named("UTILIZATION-legacy-SERVER-unprotected");
        var harness = scenario.harness(directory);
        harness.primeHealthStage();
        DatacenterSimulationStepSnapshot first = harness.step();
        SimulationTick firstTick = harness.engine().currentTick();
        harness.primeHealthStage();
        DatacenterSimulationStepSnapshot second = harness.step();
        SimulationTick secondTick = harness.engine().currentTick();

        // The genuine captures must pass unchanged.
        var honest = new EnergyLedgerCheck(scenario.id() + " honest");
        honest.verify(first, firstTick, 1);
        honest.verify(second, secondTick, 2);

        double publishedWatts = publishedItPowerWatts(second);
        double honestIncrementWh = publishedWatts * secondTick.deltaSeconds() / 3600.0;
        DatacenterSimulationStepSnapshot doubleCounted = withConsumedEnergy(second,
                second.energySnapshot().consumedEnergyWh() + honestIncrementWh);

        // The removed rule only demanded that the ledger reach the energy of the last tick alone,
        // so counting that tick twice satisfied it comfortably.
        double removedLowerBoundWh = publishedWatts * secondTick.deltaSeconds() / 3600.0;
        assertTrue(doubleCounted.energySnapshot().consumedEnergyWh() >= removedLowerBoundWh - removedLowerBoundWh * 1e-9,
                "the removed lower bound would have accepted the double count: "
                        + doubleCounted.energySnapshot().consumedEnergyWh() + " Wh >= " + removedLowerBoundWh + " Wh");

        var detecting = new EnergyLedgerCheck(scenario.id() + " double counted");
        detecting.verify(first, firstTick, 1);
        AssertionError failure = assertThrows(AssertionError.class,
                () -> detecting.verify(doubleCounted, secondTick, 2),
                "the per-tick increment must reject a duplicated tick");
        assertTrue(failure.getMessage().contains("increment Wh"), failure.getMessage());
    }

    /** Rebuilds a capture with a different published ledger, leaving every other value untouched. */
    private static DatacenterSimulationStepSnapshot withConsumedEnergy(
            DatacenterSimulationStepSnapshot snapshot, double consumedEnergyWh) {
        var energy = snapshot.energySnapshot();
        return new DatacenterSimulationStepSnapshot(
                new EnergyConsumptionSnapshot(energy.tickIndex(), energy.elapsedSeconds(),
                        energy.totalItPowerWatts(), consumedEnergyWh, energy.servers()),
                snapshot.temperatureSnapshot(), snapshot.healthSnapshot(), snapshot.coolingSnapshot(),
                snapshot.operationalSnapshot(), snapshot.coupledThermalSnapshot());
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
        var ledger = new EnergyLedgerCheck("power-driven " + granularity);
        harness.primeHealthStage();
        var first = harness.step();
        assertEquals(scenario.expectedStages(), harness.engine().lastTickStages(), granularity);
        assertEquals(scenario.expectedSystemCount(), harness.engine().systemCount(), granularity);
        assertTrue(first.energySnapshot().totalItPowerWatts() > 0, granularity);
        ledger.verify(first, harness.engine().currentTick(), 1);
        harness.primeHealthStage();
        ledger.verify(harness.step(), harness.engine().currentTick(), 2);
    }

    /**
     * Verifies the published energy ledger tick by tick against the power each capture publishes.
     *
     * <p>One instance follows one simulation. It keeps the expected total it accumulates itself and
     * the last value the ledger published as two separate quantities, so a tick is checked twice:
     * its increment against the power and duration of that tick, and the running total against the
     * independent sum of every expected increment since zero. Neither expectation reads the ledger
     * it is checking.</p>
     *
     * <p>Only server power is counted, including thermal standby, because the ledger is the IT
     * energy ledger; room and rack cooling are published separately and are excluded here.</p>
     */
    private static final class EnergyLedgerCheck {

        private final String context;
        private final double configuredStepSeconds;
        private final List<String> trace = new ArrayList<>();
        private double expectedAccumulatedWh;
        private double lastPublishedWh;
        private double previousElapsedSeconds;

        EnergyLedgerCheck(String context) {
            this.context = context;
            Duration step = CharacterizationScenario.tickDuration();
            this.configuredStepSeconds = step.toSeconds() + step.toNanosPart() / 1_000_000_000.0;
        }

        /**
         * Verifies one completed tick.
         *
         * @param snapshot capture of the completed tick
         * @param tick the tick the engine just executed, read without advancing it again
         * @param expectedTickIndex index this tick must carry
         */
        void verify(DatacenterSimulationStepSnapshot snapshot, SimulationTick tick, long expectedTickIndex) {
            var energy = snapshot.energySnapshot();
            String where = context + " tick " + expectedTickIndex;
            assertEquals(expectedTickIndex, energy.tickIndex(), where + ": tick index");
            assertEquals(expectedTickIndex, tick.index(), where + ": engine tick index");

            double stepSeconds = tick.deltaSeconds();
            assertTrue(stepSeconds > 0.0, where + ": step duration must be positive but was " + stepSeconds);
            assertEquals(configuredStepSeconds, stepSeconds, 0.0, where + ": step duration");
            // The duration of this step alone, never the accumulated simulated time.
            assertEquals(stepSeconds, energy.elapsedSeconds() - previousElapsedSeconds, 1e-9,
                    where + ": simulated time must advance by exactly one step");

            double publishedWatts = publishedItPowerWatts(snapshot);
            String magnitudes = " (" + stepSeconds + " s, " + publishedWatts + " W published)";
            double expectedIncrementWh = publishedWatts * stepSeconds / 3600.0;
            double actualIncrementWh = energy.consumedEnergyWh() - lastPublishedWh;
            assertEquals(expectedIncrementWh, actualIncrementWh, energyTolerance(expectedIncrementWh),
                    where + magnitudes + ": increment Wh");

            expectedAccumulatedWh += expectedIncrementWh;
            assertEquals(expectedAccumulatedWh, energy.consumedEnergyWh(), energyTolerance(expectedAccumulatedWh),
                    where + magnitudes + ": accumulated Wh");

            trace.add(String.format(Locale.ROOT,
                    "tick %d | %.4f W | %.1f s | increment %.9f / %.9f Wh | accumulated %.9f / %.9f Wh",
                    expectedTickIndex, publishedWatts, stepSeconds, expectedIncrementWh, actualIncrementWh,
                    expectedAccumulatedWh, energy.consumedEnergyWh()));
            lastPublishedWh = energy.consumedEnergyWh();
            previousElapsedSeconds = energy.elapsedSeconds();
        }

        /** Returns to the state of a simulation that has not run a tick yet. */
        void restart() {
            expectedAccumulatedWh = 0.0;
            lastPublishedWh = 0.0;
            previousElapsedSeconds = 0.0;
            trace.add("engine reset");
        }

        /** Returns the independently accumulated expectation, in watt-hours. */
        double expectedAccumulatedWh() {
            return expectedAccumulatedWh;
        }

        /** Returns one expected/actual line per verified tick, for diagnostics only. */
        List<String> trace() {
            return List.copyOf(trace);
        }
    }

    /** Sums the server power one capture publishes, thermal standby included, in double precision. */
    private static double publishedItPowerWatts(DatacenterSimulationStepSnapshot snapshot) {
        return snapshot.energySnapshot().servers().stream()
                .mapToDouble(ServerEnergySnapshot::currentPowerWatts).sum();
    }

    /** Returns the slack allowed for an energy comparison of the given magnitude. */
    private static double energyTolerance(double magnitudeWh) {
        return ENERGY_ABSOLUTE_TOLERANCE_WH + Math.abs(magnitudeWh) * ENERGY_RELATIVE_TOLERANCE;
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
