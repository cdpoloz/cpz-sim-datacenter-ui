package com.cpz.sim.datacenter.ui.ui;

import com.cpz.processing.controls.controls.label.Label;
import com.cpz.processing.controls.core.overlay.OverlayManager;
import com.cpz.processing.controls.core.overlay.notification.NotificationManager;
import com.cpz.processing.controls.core.overlay.notification.NotificationSeverity;
import com.cpz.sim.datacenter.config.json.JsonDatacenterConfigLoader;
import com.cpz.sim.datacenter.health.ThermalAlertLevel;
import com.cpz.sim.datacenter.input.SimulatedRackTemperatureInputSource;
import com.cpz.sim.datacenter.model.HardwareStatus;
import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.sim.datacenter.model.ThermalProtectionState;
import com.cpz.sim.datacenter.snapshot.HealthSnapshot;
import com.cpz.sim.datacenter.snapshot.ServerHealthSnapshot;
import com.cpz.sim.datacenter.ui.app.ApplicationContext;
import com.cpz.sim.datacenter.ui.main.Launcher;
import com.cpz.sim.datacenter.ui.main.Sketch;
import com.cpz.sim.datacenter.ui.runtime.RuntimeSession;
import com.cpz.sim.datacenter.ui.simulation.SimulationContainer;
import com.cpz.sim.datacenter.ui.simulation.SimulationManager;
import com.cpz.sim.foundation.time.SimulationTick;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import processing.core.PApplet;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static com.cpz.sim.datacenter.health.ServerAlertReason.HIGH_TEMPERATURE;
import static com.cpz.sim.datacenter.health.ThermalAlertLevel.CRITICAL;
import static com.cpz.sim.datacenter.health.ThermalAlertLevel.ELEVATED;
import static com.cpz.sim.datacenter.health.ThermalAlertLevel.NORMAL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThermalAlertParityTest {
    private static final RackLocation RACK = new RackLocation("C01", "R01");
    private static final String SLOT = "S01";
    private static final int ELEVATED_ACTIVATION = 12;
    private static final int CRITICAL_ACTIVATION = 28;
    private static final int CRITICAL_RECOVERY = 64;
    private static final int ELEVATED_RECOVERY = 76;

    @Test
    void onlineServerCrossesBothBandsAtTheSameTicksInClassicAndRuntime(@TempDir Path directory) throws Exception {
        Path configuration = temperatureDrivenConfiguration(directory);
        var properties = new Properties();
        try (var reader = Files.newBufferedReader(Path.of("data/config.properties"))) {
            properties.load(reader);
        }
        // Use exact readings as thresholds so the test exercises inclusive boundaries on both ramps.
        var source = new SimulatedRackTemperatureInputSource();
        setThresholdAt(properties, "alert-threshold", source, ELEVATED_ACTIVATION);
        setThresholdAt(properties, "recovery-threshold", source, ELEVATED_RECOVERY);
        setThresholdAt(properties, "critical-alert-threshold", source, CRITICAL_ACTIVATION);
        setThresholdAt(properties, "critical-recovery-threshold", source, CRITICAL_RECOVERY);

        var classic = new SimulationContainer();
        var classicManager = startClassic(classic, configuration, properties);
        var runtimeDefinition = new JsonDatacenterConfigLoader().load(configuration);
        var runtime = new RuntimeSession(runtimeDefinition, properties);
        var classicNotifications = new NotificationManager(new PApplet(), new OverlayManager());
        var runtimeNotifications = new NotificationManager(new PApplet(), new OverlayManager());
        try {
            var classicAlerts = new SimulationAlertNotifier(classicNotifications, classic.datacenterDefinition().alertPolicy());
            var runtimeAlerts = new SimulationAlertNotifier(runtimeNotifications, runtimeDefinition.alertPolicy());
            for (int tick = 1; tick <= ELEVATED_RECOVERY + 1; tick++) {
                if (tick > 1) {
                    classic.engine().step();
                    classicManager.updateSnapshots();
                    runtime.step();
                }
                var classicHealth = classic.healthSnapshot();
                var runtimeHealth = runtime.snapshot().healthSnapshot();
                String tickLabel = "tick " + tick;
                assertEquals(tick, classicHealth.tickIndex(), tickLabel);
                assertEquals(classicHealth.tickIndex(), runtimeHealth.tickIndex(), tickLabel);
                var classicServer = serverAt(classicHealth);
                var runtimeServer = serverAt(runtimeHealth);
                assertEquals(readingAt(source, tick), classicServer.temperatureCelsius(), tickLabel);
                assertEquals(classicServer, runtimeServer, tickLabel);

                var expected = expectedLevel(tick);
                assertEquals(expected, runtimeServer.thermalAlertLevel(), tickLabel);
                assertEquals(expected == NORMAL ? HardwareStatus.OK : HardwareStatus.ALERT, runtimeServer.status(), tickLabel);
                assertEquals(ThermalProtectionState.NORMAL, runtimeServer.thermalProtectionState(), tickLabel);

                classicAlerts.update(classicHealth);
                runtimeAlerts.update(runtimeHealth);
                var classicActive = classicAlerts.activeAlerts().stream().filter(alert -> alert.location().equals(classicServer.location())).toList();
                var runtimeActive = runtimeAlerts.activeAlerts().stream().filter(alert -> alert.location().equals(runtimeServer.location())).toList();
                assertEquals(classicActive, runtimeActive, tickLabel);
                if (expected == NORMAL) {
                    assertTrue(runtimeActive.isEmpty(), tickLabel);
                } else {
                    assertEquals(1, runtimeActive.size(), tickLabel);
                    var alert = runtimeActive.getFirst();
                    assertEquals(Set.of(HIGH_TEMPERATURE), alert.visibleReasons(), tickLabel);
                    assertEquals(expected, alert.thermalAlertLevel(), tickLabel);
                    assertEquals(expected == CRITICAL ? NotificationSeverity.ERROR : NotificationSeverity.WARNING, alert.severity(), tickLabel);
                    assertEquals(expected == CRITICAL ? "Critical temperature" : "High temperature", alert.conditionText(), tickLabel);
                }
            }
        } finally {
            classicNotifications.dispose();
            runtimeNotifications.dispose();
        }
    }

    private static Path temperatureDrivenConfiguration(Path directory) throws Exception {
        var mapper = new ObjectMapper();
        var root = (ObjectNode) mapper.readTree(Path.of("data/config/datacenter.json").toFile());
        root.put("dataInputMode", "TEMPERATURE_DRIVEN");
        root.put("temperatureInputGranularity", "RACK");
        root.remove(Set.of("roomAirTemperature", "rackCooling"));
        Path configuration = directory.resolve("temperature-driven.json");
        mapper.writeValue(configuration.toFile(), root);
        return configuration;
    }

    private static SimulationManager startClassic(SimulationContainer classic, Path configuration, Properties properties) {
        var sketch = new Sketch() {
            @Override
            public String dataPath(String path) {
                return Path.of("data", path).toAbsolutePath().toString();
            }
        };
        var controls = new UiComponentContainer();
        controls.setLabels(Map.of("lblSimulationValue", new Label(sketch, "lblSimulationValue", "", 0, 0, 1, 1)));
        controls.setButtonsPlay(Map.of());
        var manager = new SimulationManager(new ApplicationContext(sketch), classic, controls);
        var original = new Properties();
        original.putAll(Launcher.PROPS);
        String configurationKey = "simulation.datacenter.config";
        String originalConfiguration = System.getProperty(configurationKey);
        try {
            Launcher.PROPS.clear();
            Launcher.PROPS.putAll(properties);
            System.setProperty(configurationKey, configuration.toString());
            manager.initialize();
            manager.initializeInitialSimulationState();
            manager.updateSnapshots();
            return manager;
        } finally {
            Launcher.PROPS.clear();
            Launcher.PROPS.putAll(original);
            if (originalConfiguration == null) System.clearProperty(configurationKey);
            else System.setProperty(configurationKey, originalConfiguration);
        }
    }

    private static ServerHealthSnapshot serverAt(HealthSnapshot snapshot) {
        return snapshot.servers().stream()
                .filter(server -> server.location().rackLocation().equals(RACK) && server.slot().equals(SLOT))
                .findFirst().orElseThrow();
    }

    private static void setThresholdAt(Properties properties, String key, SimulatedRackTemperatureInputSource source, int tick) {
        properties.setProperty("simulation.health.temperature." + key + "-celsius", Double.toString(readingAt(source, tick)));
    }

    private static double readingAt(SimulatedRackTemperatureInputSource source, int tick) {
        return source.temperatureCelsius(RACK, new SimulationTick(tick, Duration.ofMinutes(tick), Duration.ofMinutes(1)));
    }

    private static ThermalAlertLevel expectedLevel(int tick) {
        if (tick < ELEVATED_ACTIVATION || tick >= ELEVATED_RECOVERY) return NORMAL;
        if (tick < CRITICAL_ACTIVATION || tick >= CRITICAL_RECOVERY) return ELEVATED;
        return CRITICAL;
    }
}
