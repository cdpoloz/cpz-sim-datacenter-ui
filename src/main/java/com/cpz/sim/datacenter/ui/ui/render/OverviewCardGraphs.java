package com.cpz.sim.datacenter.ui.ui.render;

import com.cpz.sim.datacenter.history.DatacenterSimulationStepSnapshot;
import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.sim.datacenter.snapshot.ServerTemperatureSnapshot;
import com.cpz.sim.datacenter.ui.ui.MetricPresentation;
import processing.core.PApplet;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.ToDoubleFunction;

import static com.cpz.sim.datacenter.ui.main.Launcher.PROPS;
import static com.cpz.sim.datacenter.ui.util.Constants.COLOR_BLUE_LABEL;

/** The five history plots inside the Global Overview cards. */
public final class OverviewCardGraphs {
    private final PApplet sketch;
    private final IntFunction<List<DatacenterSimulationStepSnapshot>> history;
    private TemperatureGraphRange temperatureRange = new TemperatureGraphRange(0, 80);

    public OverviewCardGraphs(PApplet sketch, IntFunction<List<DatacenterSimulationStepSnapshot>> history) {
        this.sketch = sketch;
        this.history = history;
    }

    public void updateTemperatureRange(RackLocation rack, double configuredMaximum) {
        int count = Math.max(1, (int) ((coordinate("ui.hottest.server.temperature", "max.x")
                - coordinate("ui.hottest.server.temperature", "min.x")) * sketch.width));
        var values = new ArrayList<Double>();
        for (var step : history.apply(count)) {
            values.add(selectedRackHottestServer(step, rack));
            values.add(averageTemperature(step));
            values.add(maximumRackTemperature(step));
            values.add(step.operationalSnapshot().roomAirTemperatureCelsius());
        }
        temperatureRange = TemperatureGraphRange.from(values, configuredMaximum);
    }

    public TemperatureGraphRange temperatureRange() {
        return temperatureRange;
    }

    public void draw() {
        sketch.pushStyle();
        sketch.strokeWeight(Float.parseFloat(PROPS.getProperty("ui.global.overview.graph.stroke.weigth")) * sketch.height);
        sketch.stroke(COLOR_BLUE_LABEL);
        drawSeries("ui.average.room.temperature", OverviewCardGraphs::averageTemperature,
                temperatureRange.minimum(), temperatureRange.maximum());
        drawSeries("ui.maximum.rack.temperature", OverviewCardGraphs::maximumRackTemperature,
                temperatureRange.minimum(), temperatureRange.maximum());
        drawSeries("ui.average.it.load", step -> step.operationalSnapshot().hasOnlineServers()
                ? step.operationalSnapshot().totalItUtilization() * 100.0 : 0.0, 0, 100);
        drawSeries("ui.hvac.load", step -> step.globalCoolingCapacityUtilization().orElse(Double.NaN) * 100.0, 0, 100);
        drawSeries("ui.total.electrical.load", step -> step.operationalSnapshot().totalFacilityPowerWatts() / 1_000_000.0,
                0, .35);
        sketch.popStyle();
    }

    private void drawSeries(String key, ToDoubleFunction<DatacenterSimulationStepSnapshot> metric,
                            double minimum, double maximum) {
        float left = coordinate(key, "min.x") * sketch.width;
        int count = (int) ((coordinate(key, "max.x") - coordinate(key, "min.x")) * sketch.width);
        float top = coordinate(key, "min.y") * sketch.height;
        float bottom = coordinate(key, "max.y") * sketch.height;
        double previous = Double.NaN;
        int index = 0;
        for (var step : history.apply(count)) {
            double value = metric.applyAsDouble(step);
            if (Double.isFinite(previous) && Double.isFinite(value)) {
                sketch.line(left + index, y(value, minimum, maximum, top, bottom),
                        left + index - 1, y(previous, minimum, maximum, top, bottom));
            }
            previous = value;
            index++;
        }
    }

    private static float y(double value, double minimum, double maximum, float top, float bottom) {
        return Math.clamp(PApplet.map((float) value, (float) minimum, (float) maximum, bottom, top), top, bottom);
    }

    private static float coordinate(String key, String axis) {
        return Float.parseFloat(PROPS.getProperty(key + "." + axis));
    }

    static double averageTemperature(DatacenterSimulationStepSnapshot step) {
        return MetricPresentation.onlineAverageTemperatureCelsius(step.operationalSnapshot());
    }

    private static double maximumRackTemperature(DatacenterSimulationStepSnapshot step) {
        return step.operationalSnapshot().hottestRackAverageTemperatureCelsius();
    }

    static double selectedRackHottestServer(DatacenterSimulationStepSnapshot step, RackLocation rack) {
        if (rack == null) return Double.NaN;
        return step.temperatureSnapshot().servers().stream()
                .filter(server -> server.location().rackLocation().equals(rack))
                .mapToDouble(ServerTemperatureSnapshot::temperatureCelsius)
                .max().orElse(Double.NaN);
    }
}
