# Backend Simulation Integration

## Dependency boundary

This repository consumes `cpz-sim-foundation`, `cpz-sim-runtime`, and `cpz-sim-datacenter` as Maven artifacts. It does not duplicate their model or simulation algorithms. `SimulationManager` is the adapter that constructs backend types from repository configuration and exposes their latest state to UI panel updaters through `SimulationContainer`.

`SimulationContainer` holds configuration/model objects, runtime services, snapshot providers, and the current cooling, energy, temperature, health, and operational snapshots.

## Initialization flow

`SimulationManager.initialize()` performs these stages in order:

1. Read timer period/speed properties and initialize play/speed controls.
2. Load the active datacenter JSON and create the backend model.
3. Create deterministic Perlin/fractal-noise workload input (seed `1234L`) and scale it with configured server workload factors.
4. Create a `SimulationClock` with a one-minute simulation tick and its `SimulationEngine`.
5. Register the whole backend tick once with `DatacenterSimulationCompositionFactory`.
6. Construct energy, temperature, and health snapshot providers from the systems that composition exposes.
7. Load hot-aisle mapping and build the column lookup.
8. Create operational snapshot server groups for every mapped aisle.

`DatacenterSimulationComposition` owns the tick order: thermal protection, authoritative input, zone cooling coordination on the uncoupled route, the matching thermal owner, then health and energy. In legacy utilization mode that reads as workload, power consumption, cooling snapshot update, temperature, health and energy consumption. In temperature-driven mode observed rack/aisle input is followed by cooling diagnostics, health and energy, without a power-based thermal overwrite. Later stages consume state produced earlier in the same simulation tick, so the UI no longer assembles that order itself.

Registration happens once, before the first step, and never advances the clock. The UI keeps the engine, its clock, the timer, the input sources, the health thresholds it reads from `data/config.properties`, and the decision of when to step and capture.

### Interactive power input by rack

In an installation JSON selected with `-Dsimulation.datacenter.config`, set
`"dataInputMode": "POWER_DRIVEN"` and `"powerInputGranularity": "RACK"`. Both
CLASSIC and RUNTIME ask the backend factory for the configured source. With
`RACK`, it generates one synthetic rack total in watts per active rack and tick,
then distributes it among online servers by dynamic power range, subject to
each server's maximum. The backend clears the cached allocations when the
engine resets. Snapshots report effective server power, including thermal
protection or standby where applicable.

Check that the header displays `POWER DRIVEN - RACK` and the selected rack marks
per-slot power as inferred. Use the same configuration and tick to compare
rack and slot values in CLASSIC and RUNTIME. Select `SERVER` to generate
power individually using the existing seeded noise. Electrical dataset replay
continues to require `SERVER` granularity.

## Time and stepping

The backend `SimulationClock` advances one simulated minute per `SimulationEngine.step()`. The UI's `Timer` decides how often a step occurs in wall-clock milliseconds. It is polled from Processing's `draw()` loop rather than running the backend on another thread.

This single-threaded arrangement avoids concurrent mutation while controls and renderers read snapshots. The selected speed factor changes the timer period, not the backend tick duration. For example, factor `2` halves the real-time wait while each engine step still represents one simulated minute.

## Snapshot flow

An engine step changes backend state but does not directly mutate controls:

```text
Timer pulse
  -> SimulationEngine.step()
  -> UiStateContainer.updateSnapshots = true
  -> energy snapshot
  -> temperature snapshot
  -> health snapshot
  -> combined DatacenterOperationalSnapshot
  -> UiStateContainer.updateUI = true
  -> panel updaters mutate controls
```

The operational snapshot provider combines the three domain snapshots and produces rack/server-group metrics used throughout the UI. Hot-aisle definitions become operational server groups by collecting every server location in their configured columns.

## Cooling integration

The datacenter definition creates backend `CoolingConfiguration`, `CoolingSystem`, zones, and units. A `CoolingSnapshotCoordinator` produces the cooling snapshot used both by the temperature reference provider and selected-aisle metrics.

UI cooling toggles change `CoolingSystem` enabled state using stable backend unit codes. The next engine step and snapshot cycle propagates the effect through cooling, temperature, health, and UI metrics. See [Input and controls](controllers.md#cooling-toggles) for code mapping and recursion safeguards.

## UI projections

- The room view uses operational rack and aisle-group snapshots.
- The selected rack view joins per-server energy, temperature, and health snapshots by `ServerLocation`, plus its `RackOperationalSnapshot`.
- The selected aisle view combines an operational server group with an aggregate of cooling zones that contain any server location in the aisle's columns.
- The temperature scale is calculated once from backend ambient temperature and server thermal/max-power configuration.

The UI assumes the backend definition, hot-aisle mapping, and control-code layout describe the same physical room. Inconsistencies generally fail fast with missing rack, group, toggle, or indicator errors rather than being silently ignored.

## Coupled room-air route

With explicit `roomAirTemperature` configuration, utilization/power input is
followed by exactly one `CoupledRoomTemperatureSystem`, then health and energy.
The zone cooling coordination stage and the temperature updater are not registered
in parallel.
The coupled owner reads the same unit controls and exposes a read-only mixed-air
cooling snapshot, so UI toggles, electrical load and PUE remain available. No
zone-air thermal tick is run during capture. Inlet/exhaust fields in this route
are a global mixed-air projection, not a separate spatial model.

`DatacenterSimulationHistoryRecorder` captures the coupled ledger and room-air
snapshot at the same tick as the server snapshots. Existing accessors remain
server averages; `roomAirTemperatureCelsius()` is NaN when unconfigured.
The top room label and additional green trend line use this separate accessor.
The lower average-server panel, rack colors and health thresholds stay on internal
server temperatures. Facility load labels and charts read backend electrical
totals rather than estimating HVAC consumption using a temporary COP.

Resetting the engine clears coupled cooling/air captures and restores initial
thermal state; clear the history recorder before recording a replay. The legacy
temperature system now also restores its initial thermal state on engine reset.

## Integrated rack cooling

See [rack cooling](rack-cooling.md) for the example JSON, selected-rack fan,
local air and thermal readouts, and combined facility electrical metrics.
