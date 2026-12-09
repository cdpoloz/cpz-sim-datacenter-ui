package com.cpz.sim.datacenter.ui.ui;

import com.cpz.processing.controls.controls.label.Label;
import com.cpz.sim.datacenter.ui.app.ApplicationContext;
import com.cpz.sim.datacenter.ui.main.Launcher;
import com.cpz.sim.datacenter.ui.main.Sketch;
import com.cpz.sim.datacenter.ui.simulation.SimulationContainer;
import com.cpz.sim.datacenter.ui.simulation.SimulationManager;

import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;

/** Starts the CLASSIC simulation graph without opening a Processing window. */
final class ClassicSimulationFixture {
    private ClassicSimulationFixture() {
    }

    static SimulationManager start(SimulationContainer simulation, Path configuration, Properties properties) {
        var sketch = new Sketch() {
            @Override
            public String dataPath(String path) {
                return Path.of("data", path).toAbsolutePath().toString();
            }
        };
        var controls = new UiComponentContainer();
        controls.setLabels(Map.of("lblSimulationValue", new Label(sketch, "lblSimulationValue", "", 0, 0, 1, 1)));
        controls.setButtonsPlay(Map.of());
        var manager = new SimulationManager(new ApplicationContext(sketch), simulation, controls);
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
}
