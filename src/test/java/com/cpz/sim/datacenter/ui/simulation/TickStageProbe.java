package com.cpz.sim.datacenter.ui.simulation;

import com.cpz.sim.datacenter.model.Datacenter;
import com.cpz.sim.datacenter.model.HardwareStatus;
import com.cpz.sim.datacenter.model.Server;
import com.cpz.sim.datacenter.model.ServerLocation;
import com.cpz.sim.datacenter.model.ThermalProtectionState;
import com.cpz.sim.datacenter.snapshot.CoolingSnapshot;
import com.cpz.sim.datacenter.system.TemperatureSystem;
import com.cpz.sim.datacenter.temperature.ServerThermalState;
import com.cpz.sim.foundation.engine.Simulatable;
import com.cpz.sim.foundation.engine.SimulationEngine;
import com.cpz.sim.foundation.time.SimulationClock;
import com.cpz.sim.foundation.time.SimulationTick;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

/**
 * Engine that records which observable state each registered system changes during a tick.
 *
 * <p>The probe is a drop-in {@link SimulationEngine}: the composition under test registers its
 * systems exactly as it does in production, and every registration is wrapped so the probe can
 * read the observable model state immediately before and after that system runs.</p>
 *
 * <p>Stages are described by <em>what they changed</em>, never by their class, so a trace recorded
 * today keeps its meaning after the composition is extracted, renamed, merged or moved to the
 * backend. The simple type names are retained only for diagnostic output and are never asserted.</p>
 *
 * <p>The backend composition owns the per-server thermal state store and creates it while
 * registering on this engine, so the store is bound afterwards through
 * {@link #observeTemperatures(TemperatureSystem)}, before the first step and before any system has
 * run. This mirrors {@code CompositionStageProbe} of the backend, which keeps both traces directly
 * comparable.</p>
 *
 * @author CPZ
 */
public final class TickStageProbe extends SimulationEngine {

    /** Observable effects of one registered position during one tick. */
    public record StageEffects(
            int position,
            boolean thermalProtection,
            boolean utilization,
            boolean power,
            boolean serverTemperature,
            boolean hardwareStatus,
            boolean coolingCapture,
            boolean accumulatedEnergy
    ) {

        /** Returns the canonical label of this stage, or {@code none} when it changed nothing. */
        public String label() {
            List<String> changes = new ArrayList<>();
            if (thermalProtection) changes.add("protection");
            if (utilization) changes.add("utilization");
            if (power) changes.add("power");
            if (serverTemperature) changes.add("temperature");
            if (hardwareStatus) changes.add("status");
            if (coolingCapture) changes.add("cooling");
            if (accumulatedEnergy) changes.add("energy");
            return changes.isEmpty() ? "none" : String.join("+", changes);
        }

        /** Indicates that this stage published authoritative input for the tick. */
        public boolean input() {
            return utilization || power;
        }
    }

    private record ModelState(
            Map<ServerLocation, ThermalProtectionState> thermalProtection,
            Map<ServerLocation, Double> utilization,
            Map<ServerLocation, Double> power,
            Map<ServerLocation, Double> temperature,
            Map<ServerLocation, HardwareStatus> status
    ) {
    }

    private final Datacenter datacenter;
    private TemperatureSystem temperatures;
    private final List<String> registeredTypeNames = new ArrayList<>();
    private final List<StageEffects> effects = new ArrayList<>();
    private final List<Integer> resetOrder = new ArrayList<>();
    private Supplier<Optional<CoolingSnapshot>> coolingCapture = Optional::empty;
    private DoubleSupplier accumulatedEnergyWh = () -> 0.0;

    /**
     * Creates a probe over the model state that the registered systems share.
     *
     * @param clock logical clock, configured exactly as the interactive compositions configure it
     * @param datacenter runtime model read for utilization, power, status and protection
     */
    public TickStageProbe(SimulationClock clock, Datacenter datacenter) {
        super(clock);
        this.datacenter = Objects.requireNonNull(datacenter, "datacenter must not be null");
    }

    /**
     * Observes the per-server thermal state store the composition under test created.
     *
     * <p>Bound after construction because the composition owns that store and is itself built while
     * registering on this engine. No system has run at that point.</p>
     *
     * @param store effective thermal state store of the registered composition
     */
    public void observeTemperatures(TemperatureSystem store) {
        temperatures = Objects.requireNonNull(store, "store must not be null");
    }

    /**
     * Observes the cooling capture published by the composition under test.
     *
     * <p>Bound after construction because the composition owns its cooling capture and is itself
     * built while registering on this engine.</p>
     *
     * @param supplier latest cooling capture; a new instance marks a fresh capture
     */
    public void observeCoolingCapture(Supplier<Optional<CoolingSnapshot>> supplier) {
        coolingCapture = Objects.requireNonNull(supplier, "supplier must not be null");
    }

    /**
     * Observes the accumulated electrical energy ledger of the composition under test.
     *
     * @param supplier accumulated IT energy in watt-hours
     */
    public void observeAccumulatedEnergy(DoubleSupplier supplier) {
        accumulatedEnergyWh = Objects.requireNonNull(supplier, "supplier must not be null");
    }

    @Override
    public void register(Simulatable system) {
        Objects.requireNonNull(system, "system must not be null");
        int position = registeredTypeNames.size();
        registeredTypeNames.add(system.getClass().getSimpleName());
        super.register(new Simulatable() {

            @Override
            public void update(SimulationTick tick) {
                ModelState before = capture();
                CoolingSnapshot coolingBefore = coolingCapture.get().orElse(null);
                double energyBefore = accumulatedEnergyWh.getAsDouble();
                system.update(tick);
                ModelState after = capture();
                effects.add(new StageEffects(
                        position,
                        !before.thermalProtection().equals(after.thermalProtection()),
                        !before.utilization().equals(after.utilization()),
                        !before.power().equals(after.power()),
                        !before.temperature().equals(after.temperature()),
                        !before.status().equals(after.status()),
                        coolingBefore != coolingCapture.get().orElse(null),
                        energyBefore != accumulatedEnergyWh.getAsDouble()
                ));
            }

            @Override
            public void reset() {
                resetOrder.add(position);
                system.reset();
            }
        });
    }

    @Override
    public SimulationTick step() {
        if (temperatures == null) throw new IllegalStateException("observeTemperatures must be bound before stepping");
        effects.clear();
        return super.step();
    }

    @Override
    public void reset() {
        effects.clear();
        resetOrder.clear();
        super.reset();
    }

    /** Returns the effects of every registered position during the last completed tick. */
    public List<StageEffects> lastTickEffects() {
        return List.copyOf(effects);
    }

    /** Returns the canonical stage labels of the last completed tick, in execution order. */
    public List<String> lastTickStages() {
        return effects.stream().map(StageEffects::label).toList();
    }

    /** Returns the registered positions visited by the last {@link #reset()}, in execution order. */
    public List<Integer> lastResetOrder() {
        return List.copyOf(resetOrder);
    }

    /**
     * Returns the simple type names of the registered systems, for diagnostics only.
     *
     * <p>Never assert on these: the characterization contract is the observable stage order.</p>
     */
    public List<String> registeredTypeNames() {
        return List.copyOf(registeredTypeNames);
    }

    /** Returns the only position matching the predicate, failing when it is not unique. */
    public int singlePositionWhere(java.util.function.Predicate<StageEffects> predicate, String description) {
        List<StageEffects> matches = effects.stream().filter(predicate).toList();
        if (matches.size() != 1)
            throw new AssertionError("expected exactly one stage that " + description + " but found "
                    + matches.size() + " in " + lastTickStages());
        return matches.getFirst().position();
    }

    private ModelState capture() {
        Map<ServerLocation, ThermalProtectionState> thermalProtection = new LinkedHashMap<>();
        Map<ServerLocation, Double> utilization = new LinkedHashMap<>();
        Map<ServerLocation, Double> power = new LinkedHashMap<>();
        Map<ServerLocation, Double> temperature = new LinkedHashMap<>();
        Map<ServerLocation, HardwareStatus> status = new LinkedHashMap<>();
        for (Server server : datacenter.getServers()) {
            ServerLocation location = server.getLocation();
            thermalProtection.put(location, server.getThermalProtectionState());
            utilization.put(location, server.getUtilization());
            power.put(location, (double) server.getCurrentPowerWatts());
            status.put(location, server.getStatus());
            ServerThermalState state = temperatures.getThermalStateAt(location);
            temperature.put(location, state == null ? Double.NaN : state.getTemperatureCelsius());
        }
        return new ModelState(thermalProtection, utilization, power, temperature, status);
    }
}
