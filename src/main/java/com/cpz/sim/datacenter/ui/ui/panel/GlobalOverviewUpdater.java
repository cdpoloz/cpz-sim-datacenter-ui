package com.cpz.sim.datacenter.ui.ui.panel;

import com.cpz.processing.controls.controls.label.Label;
import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.sim.datacenter.model.ServerLocation;
import com.cpz.sim.datacenter.snapshot.*;
import com.cpz.sim.datacenter.ui.app.ApplicationComponent;
import com.cpz.sim.datacenter.ui.app.ApplicationContext;
import com.cpz.sim.datacenter.ui.simulation.SimulationContainer;
import com.cpz.sim.datacenter.ui.ui.UiComponentContainer;
import com.cpz.sim.datacenter.ui.ui.UiFormatContainer;
import com.cpz.sim.datacenter.ui.ui.HealthPresentation;
import com.cpz.sim.datacenter.ui.ui.MetricPresentation;
import com.cpz.sim.datacenter.ui.ui.selection.SelectionManager;

import java.util.Comparator;
import java.util.Optional;

/**
 * Projects simulation summary values into the Global Overview panel labels.
 *
 * @author CPZ
 */
public class GlobalOverviewUpdater extends ApplicationComponent {

    private final SimulationContainer simulationContainer;
    private final UiComponentContainer uiComponentContainer;
    private final UiFormatContainer uiFormatContainer;
    private final SelectionManager selectionManager;

    /**
     * Creates an updater for Global Overview labels.
     *
     * @param simulationContainer  simulation state and recorded history
     * @param uiComponentContainer configured UI labels
     */
    public GlobalOverviewUpdater(
            ApplicationContext context,
            SimulationContainer simulationContainer,
            UiComponentContainer uiComponentContainer,
            UiFormatContainer uiFormatContainer,
            SelectionManager selectionManager
    ) {
        super(context);
        this.simulationContainer = simulationContainer;
        this.uiComponentContainer = uiComponentContainer;
        this.uiFormatContainer = uiFormatContainer;
        this.selectionManager = selectionManager;
    }

    /**
     * Updates all currently available Global Overview labels.
     */
    public void update() {
        if (simulationContainer == null || simulationContainer.operationalSnapshot() == null) return;
        if (uiComponentContainer == null) return;
        var values = GlobalOverviewPresentation.project(simulationContainer.operationalSnapshot(),
                simulationContainer.healthSnapshot(),
                HealthPresentation.alertPolicy(simulationContainer.datacenterDefinition()), uiFormatContainer);
        GlobalOverviewPresentation.apply(values, uiComponentContainer.labels(), uiComponentContainer.indicators());
        updateDisplayedRoomTrends();
        updateRoomAirTrendLabel();
    }

    private void updateRoomAirTrendLabel() {
        Label label = uiComponentContainer.labels().get("lblTrendsAirTemperature");
        if (label == null) return;
        double air = simulationContainer.operationalSnapshot().roomAirTemperatureCelsius();
        label.setText("AIR TEMP:" + (Double.isFinite(air)
                ? String.format(java.util.Locale.ROOT, uiFormatContainer.temperature(), air) : "--"));
    }

    private void updateDisplayedRoomTrends() {
        if (!uiComponentContainer.labels().containsKey("lblTrendsMaximumTemperatureServer")
                || !uiComponentContainer.labels().containsKey("lblTrendsRoomTemperature")
                || !uiComponentContainer.labels().containsKey("lblTrendsItLoad")
                || !uiComponentContainer.labels().containsKey("lblTrendsTotalLoad")
        ) return;
        Label lblTrendsMaximumTemperatureServer = uiComponentContainer.labels().get("lblTrendsMaximumTemperatureServer");
        Label lblTrendsRoomTemperature = uiComponentContainer.labels().get("lblTrendsRoomTemperature");
        Label lblTrendsItLoad = uiComponentContainer.labels().get("lblTrendsItLoad");
        Label lblTrendsTotalLoad = uiComponentContainer.labels().get("lblTrendsTotalLoad");
        RackLocation selectedRackLocation = new RackLocation(selectionManager.selectedColumn(), selectionManager.selectedRack());
        TemperatureSnapshot temperatureSnapshot = simulationContainer.temperatureSnapshot();
        Optional<ServerTemperatureSnapshot> hottestServer =
                temperatureSnapshot
                        .servers()
                        .stream()
                        .filter(server -> server.location().column().equals(selectedRackLocation.column()))
                        .filter(server -> server.location().rackCode().equals(selectedRackLocation.rackCode()))
                        .max(Comparator.comparingDouble(ServerTemperatureSnapshot::temperatureCelsius));
        double maximumTemperatureCelsius = hottestServer.map(ServerTemperatureSnapshot::temperatureCelsius).orElse(Double.NaN);
        String hottestServerSlot =
                hottestServer
                        .map(ServerTemperatureSnapshot::location)
                        .map(ServerLocation::slot)
                        .orElse("--");
        String hottestServerLocation = selectionManager.selectedColumn() + "-" + selectionManager.selectedRack() + "-" + hottestServerSlot;
        lblTrendsMaximumTemperatureServer.setText(hottestServerLocation + ":"
                + MetricPresentation.temperature(maximumTemperatureCelsius, uiFormatContainer.temperature()));
        double roomTemperatureCelsius = MetricPresentation.onlineAverageTemperatureCelsius(simulationContainer.operationalSnapshot());
        lblTrendsRoomTemperature.setText("AVG SERVER:" + MetricPresentation.temperature(roomTemperatureCelsius, uiFormatContainer.temperature()));
        double roomItLoad = simulationContainer.operationalSnapshot().currentItPowerWatts();
        lblTrendsItLoad.setText("IT LOAD:" + MetricPresentation.power(roomItLoad, uiFormatContainer.powerKw(), uiFormatContainer.powerMw()));
        double roomTotalLoad = simulationContainer.operationalSnapshot().totalFacilityPowerWatts();
        lblTrendsTotalLoad.setText("TOTAL LOAD:" + MetricPresentation.power(roomTotalLoad, uiFormatContainer.powerKw(), uiFormatContainer.powerMw()));
    }
}
