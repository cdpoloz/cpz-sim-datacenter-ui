package com.cpz.sim.datacenter.ui.controls;

import com.cpz.processing.controls.core.overlay.tooltip.Tooltip;
import com.cpz.sim.datacenter.cooling.RackCoolingUnitDefinition;
import com.cpz.sim.datacenter.snapshot.RackCoolingUnitThermalSnapshot;

import java.util.Locale;
import java.util.Optional;
import java.util.Properties;

/** Shared CLASSIC and RUNTIME presentation of integrated rack cooling. */
public final class RackCoolingTooltip {
    private RackCoolingTooltip() { }

    public static float relativeTextSize(Properties props) {
        float size = Float.parseFloat(props.getProperty("ui.rack-cooling.tooltip.text-size", "0.00906344410876"));
        requireValidTextSize(size);
        return size;
    }

    static void requireValidTextSize(float size) {
        if (!Float.isFinite(size) || size <= 0) {
            throw new IllegalArgumentException("relative tooltip text size must be finite and positive");
        }
    }

    public static String text(RackCoolingUnitDefinition unit, boolean enabled, double electricalWatts,
                              Optional<RackCoolingUnitThermalSnapshot> lastTick) {
        return "INTERNAL RACK COOLING: " + (enabled ? "ON" : "OFF")
                + "\nHEAT REJECTION: " + unit.heatRejectionDestination()
                + "\n" + lastTick.map(value -> format("RACK AIR TEMP: %.1f°C", value.airTemperatureCelsius()))
                        .orElse("RACK AIR TEMP: --")
                + "\n" + lastTick.map(value -> format("HEAT REMOVAL: %.2f kW", value.actualCoolingPowerWatts() / 1000))
                        .orElse("HEAT REMOVAL: --")
                + "\n" + format("COOLING CAPACITY: %.2f kW", unit.ratedCoolingCapacityWatts() / 1000)
                + "\n" + format("ELECTRICAL INPUT: %.2f kW", electricalWatts / 1000);
    }

    public static void resize(Tooltip tooltip, int canvasHeight, float relativeTextSize) {
        if (canvasHeight <= 0) return;
        var style = tooltip.getStyleConfig();
        style.setTextSize(relativeTextSize * canvasHeight);
        fitText(tooltip);
    }

    static void fitText(Tooltip tooltip) {
        // The overlay uses a fixed minimum height. Reserve space for every line.
        var style = tooltip.getStyleConfig();
        style.setMinHeight(style.textPadding * 2 + style.textSize * 1.5f * tooltip.getText().lines().count());
    }

    private static String format(String format, double value) {
        return String.format(Locale.ROOT, format, value);
    }
}
