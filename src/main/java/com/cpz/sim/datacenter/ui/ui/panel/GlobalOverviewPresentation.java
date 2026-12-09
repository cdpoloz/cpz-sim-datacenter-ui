package com.cpz.sim.datacenter.ui.ui.panel;

import com.cpz.processing.controls.controls.indicator.Indicator;
import com.cpz.processing.controls.controls.label.Label;
import com.cpz.sim.datacenter.snapshot.DatacenterOperationalSnapshot;
import com.cpz.sim.datacenter.snapshot.HealthSnapshot;
import com.cpz.sim.datacenter.health.ServerAlertPolicy;
import com.cpz.sim.datacenter.ui.ui.HealthPresentation;
import com.cpz.sim.datacenter.ui.ui.MetricPresentation;
import com.cpz.sim.datacenter.ui.ui.UiFormatContainer;
import processing.core.PApplet;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import static com.cpz.sim.datacenter.ui.util.Constants.*;

/** Shared snapshot projection and control states for the two Global Overview panels. */
public final class GlobalOverviewPresentation {
    private static final List<String> COLORED_STATUSES = List.of("Normal", "Watch", "Warning", "Critical");

    private GlobalOverviewPresentation() { }

    public record Values(String averageTemperature, String maximumRackTemperature, String maximumRackLocation,
                         String itLoad, String hvacLoad, String facilityPower, String pue, int pueSegments,
                         String systemStatus) { }

    public static Values project(DatacenterOperationalSnapshot snapshot, HealthSnapshot health,
                                 ServerAlertPolicy policy, UiFormatContainer formats) {
        var rack = snapshot.hottestRackLocation();
        double watts = snapshot.totalFacilityPowerWatts();
        String megawatts = Objects.requireNonNullElse(formats.powerMw(), "%.2fMW");
        String power = Double.isFinite(watts) && watts >= 100_000.0
                ? String.format(Locale.ROOT, megawatts, watts / 1_000_000.0)
                : MetricPresentation.power(watts, Objects.requireNonNullElse(formats.powerKw(), "%.2fkW"), megawatts);
        double pue = snapshot.pue();
        int segments = Double.isFinite(pue)
                ? PApplet.constrain((int) PApplet.map((float) pue, 1.0f, 2.2f, 1, 6), 0, 6) : 0;
        String temperatureFormat = Objects.requireNonNullElse(formats.temperature(), "%.1f°C");
        double utilization = snapshot.hasOnlineServers() ? snapshot.totalItUtilization() : 0.0;
        return new Values(
                MetricPresentation.temperature(MetricPresentation.onlineAverageTemperatureCelsius(snapshot), temperatureFormat),
                MetricPresentation.temperature(rack.isPresent() ? snapshot.hottestRackAverageTemperatureCelsius()
                        : Double.NaN, temperatureFormat),
                rack.map(location -> location.column() + "-" + location.rackCode().value()).orElse("--"),
                percentage(utilization, formats),
                percentage(snapshot.globalCoolingCapacityUtilization().orElse(Double.NaN), formats),
                power, Double.isFinite(pue) ? String.format(Locale.ROOT, "%.2f", pue) : "--", segments,
                HealthPresentation.systemStatus(health, policy));
    }

    private static String percentage(double fraction, UiFormatContainer formats) {
        double percent = fraction * 100.0;
        String format = Objects.requireNonNullElse(formats.percentage(), "%.0f%%");
        return Double.isFinite(percent) ? String.format(Locale.ROOT, format, percent) : "--";
    }

    public static void apply(Values values, Map<String, Label> labels, Map<String, Indicator> indicators) {
        setText(labels, "lblAverageServerTemperatureValue", values.averageTemperature());
        setText(labels, "lblRoomMaximumRackTemperatureValue", values.maximumRackTemperature());
        setText(labels, "lblRoomMaximumRackTemperatureLocation", values.maximumRackLocation());
        setText(labels, "lblRoomItLoadValue", values.itLoad());
        setText(labels, "lblRoomHvacLoadValue", values.hvacLoad());
        setText(labels, "lblRoomTotalElectricalLoadValue", values.facilityPower());
        setText(labels, "lblRoomPueValue", values.pue());
        for (int i = 1; i <= 6; i++) setOn(indicators, "indRoomPueBar" + i, i <= values.pueSegments());

        String status = values.systemStatus();
        Label statusLabel = labels.get("lblSystemStatusValue");
        if (statusLabel != null) {
            statusLabel.setText(status);
            statusLabel.setTextColor(switch (status) {
                case "NORMAL" -> COLOR_GREEN_LABEL;
                case "WATCH" -> COLOR_BLUE_LABEL;
                case "WARNING" -> COLOR_YELLOW_LABEL;
                case "CRITICAL" -> COLOR_MAGENTA_LABEL;
                default -> COLOR_WHITE_LABEL;
            });
        }
        for (String state : COLORED_STATUSES) {
            setOn(indicators, "indSystemStatus" + state, status.equalsIgnoreCase(state));
        }
    }

    private static void setText(Map<String, Label> labels, String code, String text) {
        Label label = labels.get(code);
        if (label != null) label.setText(text);
    }

    private static void setOn(Map<String, Indicator> indicators, String code, boolean on) {
        if (indicators == null) return;
        Indicator indicator = indicators.get(code);
        if (indicator != null) indicator.setOn(on);
    }
}
