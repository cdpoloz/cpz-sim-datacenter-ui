package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.toggle.config.ToggleConfig;
import com.cpz.processing.controls.controls.toggle.config.ToggleConfigLoader;
import com.cpz.processing.controls.controls.toggle.config.ToggleStyleConfig;
import com.cpz.processing.controls.controls.toggle.style.ParametricToggleStyle;
import com.cpz.processing.controls.controls.toggle.style.render.SvgShapeRenderer;
import com.cpz.processing.controls.core.util.JsonConfigSupport;
import processing.core.PApplet;

final class FixedToggleConfig {
    private static final String CONFIG_PATH = "data/config/toggles.json";

    private FixedToggleConfig() {}

    static ToggleConfig load(PApplet sketch, String code) {
        var root = JsonConfigSupport.loadRequiredObject(sketch, CONFIG_PATH, "fixed toggles");
        var controls = JsonConfigSupport.getRequiredArray(root, "controls", CONFIG_PATH);
        for (int i = 0; i < controls.size(); i++) {
            var entry = controls.getJSONObject(i);
            if (code.equals(entry.getString("code"))) {
                var config = new ToggleConfigLoader(sketch).loadFromJson(entry, CONFIG_PATH);
                if (config.getTotalStates() == 2 && config.getStyle() != null && config.getStyle().getRenderer() != null
                        && "svg".equals(config.getStyle().getRenderer().getType())) {
                    return config;
                }
                break;
            }
        }
        throw new IllegalArgumentException("Missing two-state SVG toggle " + code + " in " + CONFIG_PATH);
    }

    static ParametricToggleStyle style(PApplet sketch, ToggleConfig.StyleConfig configured) {
        var colors = new ToggleStyleConfig();
        colors.stateColors = configured.getStateColors();
        colors.offFillOverride = configured.getOffFillOverride();
        colors.onFillOverride = configured.getOnFillOverride();
        colors.hoverFillOverride = configured.getHoverFillOverride();
        colors.pressedFillOverride = configured.getPressedFillOverride();
        colors.strokeOverride = configured.getStrokeOverride();
        colors.strokeColor = configured.getStrokeColor();
        colors.strokeWidth = configured.getStrokeWidth() == null ? 0f : configured.getStrokeWidth();
        colors.strokeWidthHover = configured.getStrokeWidthHover() == null ? 0f : configured.getStrokeWidthHover();
        colors.hoverBlendWithWhite = configured.getHoverBlendWithWhite();
        colors.pressedBlendWithBlack = configured.getPressedBlendWithBlack();
        colors.disabledAlpha = configured.getDisabledAlpha();
        colors.setShapeRenderer(new SvgShapeRenderer(sketch, configured.getRenderer().getPath()));
        return new ParametricToggleStyle(colors);
    }
}
