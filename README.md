# CPZ SIM Datacenter UI

![Java](https://img.shields.io/badge/Java-26+-orange)
![Status](https://img.shields.io/badge/status-active-brightgreen)
![License](https://img.shields.io/badge/license-Apache--2.0-lightgrey)
[![GitHub](https://img.shields.io/badge/GitHub-cdpoloz-181717?logo=github)](https://github.com/cdpoloz)

`cpz-sim-datacenter-ui` is the Processing-based desktop user interface for the CPZ datacenter simulation. It visualizes rack health, temperature, power, workload, cooling, and hot-aisle metrics while driving the simulation engine supplied by the separate `cpz-sim-datacenter` backend project.

The UI is intentionally thin: backend domain objects and systems produce immutable snapshots, and this project translates those snapshots into Processing controls and rendered layers.

In the classic view, rack hotspot indicators, `SYSTEM STATUS`, and notification
severity share the backend-evaluated health snapshot. A rack is critical when
any online server in that rack has `thermalAlertLevel() == CRITICAL`; the
temperature color gradient is only a display scale. Active server alerts stay
visible until backend recovery and persist while paused, with severity changes
replacing the existing item. See [Health and alerts](docs/health-alerts.md).

## Architecture at a glance

`Launcher` loads `data/config.properties` and starts the Processing `Sketch`. During `Sketch.setup()`, the application constructs its infrastructure, controls, assets, backend simulation, selection logic, panel updaters, and renderers. Most of those objects are startup-only wiring and therefore remain local variables. Only objects needed by `draw()` or a Processing input callback are retained as fields.

Each frame follows this order:

1. Poll and, when due, advance the simulation clock.
2. Refresh backend snapshots when a simulation step occurred.
3. Expand the temperature color scale and update its legend; update the header and alerts from the current snapshot.
4. Refresh controls when snapshots or user selection changed.
5. Draw static background layers.
6. Draw controls.
7. Draw the selected hot-aisle temperature gradient.
8. Draw active overlays and the static foreground overlay.

See [Architecture](docs/architecture.md), [Application lifecycle](docs/application-lifecycle.md), [Simulation integration](docs/simulation-integration.md), and [Rendering](docs/rendering.md) for the detailed flows.

## Project layout

| Path | Purpose |
| --- | --- |
| `src/main/java/com/cpz/sim/datacenter/ui/main` | Java entry point and active Processing sketch; also contains the preserved reference template. |
| `.../app` | Shared Processing context plus infrastructure containers and startup contracts. |
| `.../config` | UI-specific configuration models/loaders and reference-template configuration. |
| `.../controls` | JSON control loading, registration, and cooling-toggle behavior. |
| `.../input` | Translation and dispatch of Processing mouse events. |
| `.../resources` | Processing font and image loading. |
| `.../simulation` | Backend construction, engine stepping, snapshot capture, and simulation timing. |
| `.../ui` | UI state, number formats, update coordination, interaction routing, and header updates. |
| `.../ui/panel` | Snapshot-to-control projection for the room, selected aisle, and selected rack. |
| `.../ui/render` | Ordered drawing of controls, static imagery, overlays, and the aisle gradient. |
| `.../ui/selection` | Selected column, rack, hot aisle, and highlight state. |
| `data/config` | Window/simulation properties, control definitions, datacenter data, and hot-aisle mapping. |
| `data/img` | Background, overlay, icon, button, toggle, and indicator assets. |
| `data/font` | JetBrains Mono and its license. |
| `docs` | Architecture and developer guides. |

## Requirements

- JDK 26, matching `maven.compiler.release` in `pom.xml`.
- Apache Maven.
- A graphical environment supported by Processing's P2D renderer.
- Access to the Maven artifacts declared in `pom.xml`, including `cpz-sim-foundation`, `cpz-sim-runtime`, `cpz-sim-datacenter`, `cpz-mvvm-processing-controls`, and `cpz-utils` at the pinned versions.

Processing is consumed as the Maven dependency `org.processing:core:4.5.6`; installing the Processing IDE is not required for the Maven build.

## Build and run

Run commands from the repository root because configuration and assets are loaded from relative `data/...` paths.

### Install the CI revisions

This `pom.xml` requires `io.github.cdpoloz:cpz-sim-foundation`,
`io.github.cdpoloz:cpz-sim-runtime` and `io.github.cdpoloz:cpz-sim-datacenter`, all at
`0.1.0-SNAPSHOT`. None of the three is published to Maven Central, so those versions cannot
be resolved from a remote repository: install them locally from the commits pinned below,
in the order foundation, runtime, datacenter.

Run the following in Bash from the UI repository root using JDK 26. The three
commits match the [UI test workflow](.github/workflows/ui-tests.yml). A `0.1.0-SNAPSHOT`
is mutable and the same coordinates can hold a different build at a different commit,
so install and verify using a fresh Maven repository. Keep the shell variables
for the build and examples.

```bash
sim_build=$(mktemp -d)
sim_maven_repo="$sim_build/maven-repo"
sim_backend="$sim_build/cpz-sim-datacenter"
mkdir "$sim_maven_repo"

checkout_pinned() {
  git init -q "$1" &&
    git -C "$1" fetch -q --depth=1 "https://github.com/cdpoloz/$2.git" "$3" &&
    git -C "$1" checkout -q --detach FETCH_HEAD &&
    test "$(git -C "$1" rev-parse HEAD)" = "$3"
}

(
  set -e
  checkout_pinned "$sim_build/foundation" cpz-sim-foundation 1132896827812473e9f6edabe6c88995e0e38989
  checkout_pinned "$sim_build/runtime" cpz-sim-runtime 756d94acb4cd5c54641210121d0d04c2d1487f7c
  checkout_pinned "$sim_backend" cpz-sim-datacenter 14c8445576c26612b59a73f0f70df4a7e3d59f07

  mvn -B -ntp -Dmaven.repo.local="$sim_maven_repo" -f "$sim_build/foundation/pom.xml" -DskipTests install
  mvn -B -ntp -Dmaven.repo.local="$sim_maven_repo" -f "$sim_build/runtime/pom.xml" -DskipTests -Dmaven.javadoc.skip=true -Dgpg.skip=true install
  mvn -B -ntp -Dmaven.repo.local="$sim_maven_repo" -f "$sim_backend/pom.xml" clean install
  mvn -B -ntp -Dmaven.repo.local="$sim_maven_repo" -Djava.awt.headless=true -Dreplay.backend="$sim_backend" clean verify
)
```

Replay tests read the XLSX template and JSON from the same backend checkout
that produced the installed artifact. CI uses a sibling checkout for those
fixtures. The local command above points to the isolated checkout explicitly.

### Launch the UI

For the independent dataset view, see the [dataset replay guide](docs/dataset-replay.md), including local backend installation, new workbook generation and commands for both replay modes. The original map remains the default.

There is no Maven execution plugin or wrapper configured. To run the compiled application with Maven's resolved runtime classpath:

```bash
mvn -Dmaven.repo.local="$sim_maven_repo" dependency:build-classpath -Dmdep.outputFile=target/classpath.txt
java -cp "target/classes:$(<target/classpath.txt)" com.cpz.sim.datacenter.ui.main.Launcher
```

Choose the UI in `data/config.properties`, then restart the application. The default
`ui.mode=CLASSIC` opens `Sketch` with fixed JSON controls. To use controls generated
from the configured datacenter, set `ui.mode=RUNTIME` to open `RuntimeSketch`.

For either file setting, launch with the same command:

```bash
# ui.mode=CLASSIC opens Sketch
# ui.mode=RUNTIME opens RuntimeSketch
java -cp "target/classes:$(<target/classpath.txt)" com.cpz.sim.datacenter.ui.main.Launcher
```

An explicit JVM source takes precedence over `ui.mode`:

| JVM option | Selected sketch |
| --- | --- |
| Absent | File `ui.mode`, defaulting to `CLASSIC` when absent |
| `-Dsimulation.source=DEMO` | `Sketch` |
| `-Dsimulation.source=RUNTIME` | `RuntimeSketch` |
| `-Dsimulation.source=DATASET` | `DatasetReplaySketch` |

For example, these overrides work with either file mode:

```bash
java -Dsimulation.source=DEMO -cp "target/classes:$(<target/classpath.txt)" com.cpz.sim.datacenter.ui.main.Launcher
java -Dsimulation.source=RUNTIME -cp "target/classes:$(<target/classpath.txt)" com.cpz.sim.datacenter.ui.main.Launcher
```

DATASET requires the replay properties documented in the dataset replay guide.
Values are case sensitive and use uppercase. When consulted, an empty or unknown
`ui.mode` fails startup with an error listing `CLASSIC` and `RUNTIME`.

Runtime starts paused after one initial simulation step. Use **Play/Pausa** in
the footer to run or pause, and **−/+** to change the configured speed. The
header shows the state, factor and simulated time. Select a rack in Sala to
inspect its identity and average online server temperature; its border marks
selection while the fill indicates its state. For manual validation, check
that time and colors evolve during play, remain stable while paused, and that
selection and controls still work after resizing.

In **Pasillo seleccionado**, use ‹/› to navigate the aisles declared by the
active layout. Selecting a rack in either view synchronizes the other; choosing
an unrelated aisle clears the rack selection. The panel reports average online
server temperature and IT utilization, plus the maximum among all installed
servers (including offline servers) and its column/rack/slot. A translucent
thermal highlight marks that server's rack independently of the selected border.

The selected-rack panel shows each configured slot in backend order, including
empty slots, with server temperature, utilization, watts, health and role. `U`
and `T` identify backend high-utilization and high-temperature alert reasons;
`?` marks incomplete data. The summary reports online averages and total rack
power. Its provenance legend identifies the configured simulated input and
values inferred or assigned from that input; it does not imply measurements.
The bordered circle beside each slot shows its temperature color; gray denotes
empty, dark blue denotes offline, and a yellow border marks missing temperature.

In Sala, **Refrigeración** switches from the map to the configured SUPPLY and
EXHAUST units; **Mapa** returns to the map. The two master buttons show active
and total counts: pressing a master turns all of that type off if any are on,
or turns them all on otherwise. Unit pages use ‹/›. For a rack with integrated
cooling, click its snowflake to turn the unit on or off. Hover over the snowflake
to see the unit details while the slots remain visible. ON/OFF and electrical
power update immediately. Air temperature and extracted heat describe the last
completed simulation tick.

The selected-aisle panel displays cooling metrics alongside the rack view.
Cooling coverage, air ΔT and recirculation come
from the backend's whole-zone aggregate for the last tick; a shared zone is
included in full. SUPPLY and EXHAUST show the backend's grouped airflow assigned
to those zones in m³/s, not nominal unit airflow. Shared zones contribute in
full to each aisle, so aisle totals cannot be added as disjoint flows. The global summary shows
room air, online-server averages, hottest rack by online average, IT utilization
and last-tick IT, cooling and facility electrical power and PUE. Cooling power
includes room and integrated-rack cooling when present. Unavailable values are
shown as `--`; the displayed values remain unchanged while paused.

**Tendencias** cycles between temperatures (online server mean, hottest rack by
online mean, and room air), the selected aisle's online-server mean, online IT
utilization (%), and IT and facility electrical power (kW). Values come from
the recorder's step snapshots, including the initial step. The horizontal axis
is the simulation tick; the chart displays at most the latest 120 recorded
ticks. Missing values leave gaps. Changing selection or controls while paused
does not record a sample; the next step adds one. The runtime window remains
fixed in size.

In an IDE, select `com.cpz.sim.datacenter.ui.main.Launcher` as the main class,
set the working directory to the repository root, and choose `ui.mode` in
`data/config.properties`. Existing **VM options** using `-Dsimulation.source`
override the file mode; `DATASET` retains its replay properties. Values are case sensitive. See [runtime progress](docs/runtime-controls-progress.md).

The headless verification in [Install the CI revisions](#install-the-ci-revisions)
covers thermal-pipeline integration, cooling-control projections, graph ranges and replay.

### Runtime room configurations

RUNTIME builds the room map, aisle selector and rack detail from the backend
definition resolved by `simulation.datacenter.config`, which is read once during
setup, so another JSON produces another room without code changes. Three
reference rooms are checked in under `data/config`:

| File | Columns | Rows | Racks | Slots per rack | Slot capacity |
| --- | ---: | ---: | ---: | ---: | ---: |
| `datacenter-small.json` | 4 | 6 | 24 | 8 | 192 |
| `datacenter.json` | 8 | 12 | 96 | 12 | 1152 |
| `datacenter-large-15_slots.json` | 12 | 20 | 240 | 15 | 3600 |

Capacity counts the slots declared by the layout, not the installed servers.
`datacenter.json` places 843 servers in its 1152 slots, so its map and rack
detail include empty slots; the small and large rooms declare one server per
slot. The three rooms declare 3, 5 and 7 hot aisles respectively, which the
aisle selector follows.

`datacenter.json` is the default input and requires no JVM option. Select either
variant with one JVM option per run, with the working directory set to the
repository root so the relative path resolves:

```text
-Dsimulation.datacenter.config=data/config/datacenter-small.json
-Dsimulation.datacenter.config=data/config/datacenter-large-15_slots.json
```

In IntelliJ, add one of those lines to **VM options** of the `Launcher` run
configuration and leave **Working directory** at the repository root. Keep
`ui.mode=RUNTIME` in `data/config.properties`, or add
`-Dsimulation.source=RUNTIME`, which overrides the file mode. Restart to change
room.

The generated controls share a window of fixed size, so a larger room is
absorbed by shrinking rather than by paging: map cells divide the room area by
the declared column and row counts, and the selected-rack table spreads its
fixed vertical band across the declared slots, scaling the row text with it.
For SELECTED RACK, 15 slots per rack is the practical readability reference
Carlos adopted in the window he tested. It is a layout judgement for that
window, not a maximum imposed by the backend, the JSON format or the
configuration loader, and not a guarantee at other resolutions. An installation
that needs greater density can adapt the layout in its own UI.

## Configuration

`data/config.properties` selects the startup UI with `ui.mode=CLASSIC` or
`ui.mode=RUNTIME` and controls the window, frame rate, number formats, boundary columns, health thresholds, simulation speed factors, and selected-aisle gradient geometry. JSON files under `data/config` define the control layout and backend datacenter model. The default backend input is `data/config/datacenter.json`; JVM property `-Dsimulation.datacenter.config=/path/to/datacenter.json` selects another file. The checked-in RUNTIME rooms are compared in [Runtime room configurations](#runtime-room-configurations).

`hot-aisle-mapping.json` maps columns such as `C02` and `C03` to UI hot aisles such as `HA02`. Control codes in the JSON files are integration identifiers and must stay aligned with the code that resolves buttons, toggles, labels, and indicators.

See [Configuration and assets](docs/configuration.md) before changing configuration keys, identifiers, or files.

## Controls

- Click a column button to select its hot aisle and rack column.
- Click a left or right rack button in the selected-aisle view to select a rack on the corresponding aisle side.
- Use `tglPlay` or the Space bar to start or stop simulation stepping.
- Use `btnPlayPlus` / `btnPlayMinus`, or the Plus / Minus keys, to change the configured speed factor.
- Use an individual `tglSupply...` or `tglExhaust...` control to enable or disable its backend cooling unit.
- Use the fan in the selected rack illustration (`tglSelectedRackCooling`) to enable or disable that rack’s integrated unit, when installed.
- Use master `tglSupply` or `tglExhaust` to apply a state to every child unit of that type.

See [Input and controls](docs/controllers.md) for dispatch, selection, and toggle synchronization details.

## Room air and server temperatures

The top room indicator is `ROOM AIR TEMP`, separate from `AVG SERVER TEMP` in
the overview. The temperature trend retains the server average and adds a green
`AIR` curve. Without an explicit `roomAirTemperature` block, air reads `--` and
its curve is omitted. The checked-in datacenter now explicitly enables a 20 MJ/°C
experimental reference, starting at 24 °C with room cooling disabled. Integrated cooling is enabled on `C01-R01`, `C01-R06`, `C03-R04`, `C05-R07` and `C08-R10`. This is
not calibrated to a real room; see [reference parameters and comparisons](docs/room-air-reference.md).

When configured in utilization/power mode, the backend
`DatacenterSimulationComposition` installs one coupled thermal owner and records
air, cooling equipment and energy ledger together. Temperature-driven telemetry is preserved and is not overwritten
by a subsequent power-based temperature update; coupled air inference for that
mode is not yet supported. See [simulation integration](docs/simulation-integration.md).

## Integrated rack cooling

The default JSON includes five integrated units on `C01-R01`, `C01-R06`,
`C03-R04`, `C05-R07` and `C08-R10`. Each is initially enabled, with 4 kW thermal
capacity and 1 kW electrical power, returning heat to the room (`ROOM`). Select
`C01-R02` for a rack without integrated cooling. These are illustrative parameters,
not measurements or a controlled matched-rack experiment.

Hover over the selected-rack illustration or its fan to see a cooling tooltip
when that rack has an integrated unit. It shows live on/off state, heat destination,
local air and actual cooling from the last completed step, live electrical power
and nominal thermal capacity. The six permanent
cooling labels have been removed to preserve the rack drawing and server table.
The fan remains a separate on/off control. Global electrical load and PUE still
include the unit; `SERVER AVG` and `IT POWER` remain server-only metrics.

See [rack cooling](docs/rack-cooling.md) for configuration and behavior, and
[scenario generation and verification](docs/rack-cooling-scenarios.md) for six
complete JSON variants and launch commands.

## Development notes

The current structure separates composition from runtime work. `Sketch.setup()` is the composition root: it wires local containers and services in dependency order. `ApplicationContext` exposes the `Sketch` only to components that require Processing APIs; passive state and configuration objects do not inherit from `ApplicationComponent`. `UiUpdateCoordinator` uses `updateSnapshots` and `updateUI` as explicit invalidation flags so the 60 FPS render loop does not rebuild snapshots or controls unnecessarily.

Some methods must remain on `Sketch`: Processing discovers lifecycle and input callbacks by subclassing `PApplet`, and controls bind to sketch callback adapters during setup. Rendering helpers can be separate classes, but they call Processing through `ApplicationContext` and must execute on the sketch thread.

`src/main/java/com/cpz/sim/datacenter/ui/main/TemplateSketch.java` is intentionally retained as a reference for control types beyond Button, Label, and Toggle. It is not part of the active UI flow; `Launcher` starts `Sketch` by default; `-Dsimulation.source=DATASET` selects the independent [dataset replay view](docs/dataset-replay.md).

See [Development notes](docs/development.md) for extension guidelines and invariants.

## License and related projects

The project is licensed under Apache License 2.0; see `LICENSE`. JetBrains Mono is distributed under the SIL Open Font License 1.1; see `data/font/OFL.txt`.

Related projects: [cpz-sim-foundation](https://github.com/cdpoloz/cpz-sim-foundation), [cpz-sim-runtime](https://github.com/cdpoloz/cpz-sim-runtime), [cpz-sim-datacenter](https://github.com/cdpoloz/cpz-sim-datacenter), [cpz-mvvm-processing-controls](https://github.com/cdpoloz/cpz-mvvm-processing-controls), and [cpz-utils](https://github.com/cdpoloz/cpz-utils).

---

## Author

**Carlos Polo Zamora**  
GitHub: https://github.com/cdpoloz  
Alias: CPZ / cepezeta / cdpoloz
