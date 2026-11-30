package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.button.state.ButtonViewState;
import com.cpz.processing.controls.controls.button.style.ButtonStyle;
import com.cpz.processing.controls.controls.geometry.ControlMeasure;
import com.cpz.processing.controls.controls.toggle.state.ToggleViewState;
import com.cpz.processing.controls.controls.toggle.style.ParametricToggleStyle;
import com.cpz.processing.controls.core.theme.ThemeSnapshot;
import processing.core.PApplet;

/** Applies the CLASSIC toggle style to the RUNTIME button's pointer state. */
final class PlaybackButtonStyle implements ButtonStyle {
    private final RuntimeClock clock;
    private final ControlMeasure iconSize;
    private final ParametricToggleStyle style;

    PlaybackButtonStyle(PApplet sketch, RuntimeClock clock) {
        this.clock = clock;
        var config = FixedToggleConfig.load(sketch, "tglPlay");
        iconSize = config.getBounds().height();
        style = FixedToggleConfig.style(sketch, config.getStyle());
    }

    @Override
    public void render(PApplet sketch, ButtonViewState state, ThemeSnapshot theme) {
        float side = Math.min(iconSize.resolve(sketch.height), Math.min(state.width(), state.height()));
        style.render(sketch, new ToggleViewState(state.x(), state.y(), side, side, clock.running() ? 1 : 0,
                2, state.hovered(), state.pressed(), state.enabled()), theme);
    }

    @Override
    public ThemeSnapshot getThemeSnapshot() {
        return style.getThemeSnapshot();
    }
}
