package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.label.Label;
import com.cpz.processing.controls.controls.button.Button;
import com.cpz.processing.controls.controls.button.ButtonFactory;
import com.cpz.processing.controls.controls.button.config.ButtonConfigLoader;
import com.cpz.processing.controls.controls.button.config.ButtonStyleConfig;
import com.cpz.processing.controls.controls.config.ControlConfigLoader;
import com.cpz.processing.controls.controls.button.style.DefaultButtonStyle;
import com.cpz.processing.controls.controls.button.style.render.SvgButtonRenderer;
import com.cpz.processing.controls.controls.geometry.ControlBounds;
import com.cpz.processing.controls.controls.geometry.ControlMeasure;
import com.cpz.processing.controls.core.input.DefaultInputLayer;
import com.cpz.processing.controls.core.input.InputManager;
import com.cpz.processing.controls.core.input.KeyboardEvent;
import com.cpz.processing.controls.core.input.PointerEvent;
import com.cpz.processing.controls.core.overlay.OverlayManager;
import com.cpz.processing.controls.core.overlay.notification.NotificationManager;
import com.cpz.processing.controls.core.overlay.notification.config.NotificationConfigLoader;
import com.cpz.processing.controls.core.overlay.tooltip.config.TooltipJsonSupport;
import com.cpz.processing.controls.core.overlay.tooltip.input.TooltipInputLayer;
import com.cpz.processing.controls.core.overlay.tooltip.util.TooltipOverlayController;
import com.cpz.processing.controls.core.util.JsonConfigSupport;
import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.processing.controls.controls.label.config.LabelStyleConfig;
import com.cpz.processing.controls.controls.label.style.DefaultLabelStyle;
import com.cpz.processing.controls.controls.label.style.HorizontalAlign;
import com.cpz.processing.controls.controls.label.style.VerticalAlign;
import com.cpz.sim.datacenter.ui.input.MouseInputDispatcher;
import com.cpz.sim.datacenter.ui.resources.ResourceManager;
import com.cpz.sim.datacenter.ui.ui.HeaderText;
import com.cpz.sim.datacenter.ui.ui.HeaderBackground;
import com.cpz.sim.datacenter.ui.ui.SimulationTimeFormat;
import com.cpz.processing.controls.controls.indicator.Indicator;
import com.cpz.processing.controls.controls.indicator.IndicatorFactory;
import com.cpz.processing.controls.controls.indicator.config.IndicatorConfigLoader;
import com.cpz.sim.datacenter.ui.ui.SimulationAlertNotifier;
import com.cpz.sim.datacenter.ui.ui.WallClockLabels;
import com.cpz.sim.datacenter.ui.ui.panel.AlertsPanelUpdater;
import processing.core.PApplet;
import processing.core.PFont;
import processing.core.PImage;
import processing.data.JSONArray;
import processing.event.KeyEvent;
import processing.event.MouseEvent;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.cpz.sim.datacenter.ui.runtime.RuntimeLayout.Area.*;
import static com.cpz.sim.datacenter.ui.util.Constants.*;

/** Composes the shell and room map using public controls. */
public final class RuntimeView implements AutoCloseable {
    private static final String AISLE_NAVIGATION_CONFIG = "data/config/buttonsAisleNavigation.json";
    private static final String SPEED_BUTTONS_CONFIG = "data/config/buttonsPlay.json";
    private static final float SPEED_ICON_SIZE = .02316213494f;

    private final PApplet sketch;
    private final PImage canvasBackground;
    private final HeaderBackground headerBackground;
    private final PImage footerBackground;
    private final PImage lowerBackground;
    private RuntimeLayout layout;
    private int layoutWidth, layoutHeight;
    private final Map<RuntimeLayout.Area, Label> panelTitles = new EnumMap<>(RuntimeLayout.Area.class);
    private final RoomMapPanel mapPanel;
    private final SelectedAisleHeader aisleHeader;
    private final SelectedAisleRacks operationRacks;
    private final SelectedAisleStrip operationStrip;
    private final SelectedAisleFooter operationFooter;
    private final List<AisleNavigationButton> aisleNavigation;
    private final AisleSelection aisle;
    private String aisleSelectionStatus;
    private final RoomMap room;
    private final RuntimeSession session;
    private final RuntimeClock clock;
    private final RackPanel rackPanel;
    private final CoolingRoomPanel coolingPanel;
    private final RackCoolingPanel rackCoolingPanel;
    private final GlobalOverviewPanel overviewPanel;
    private final TrendsPanel trendsPanel;
    private final InputManager input = new InputManager();
    private final MouseInputDispatcher mouse = new MouseInputDispatcher(input);
    private final OverlayManager overlays = new OverlayManager(input.getFocusManager());
    private final TooltipOverlayController tooltips;
    private final NotificationManager notifications;
    private final SimulationAlertNotifier alertNotifier;
    private final AlertsPanelUpdater alertsPanel;
    private final List<Button> playback = new ArrayList<>();
    private final Indicator keyboardPlayPlus;
    private final Indicator keyboardPlayMinus;
    private final Label headerTitle;
    private final PFont headerFont;
    private final Label dataInputModeLabel;
    private final Label dateLabel;
    private final Label timeLabel;
    private final Label simulationTimeLabel;
    private final Indicator runningIndicator;
    private final Map<Label, Float> headerTextSizes = new LinkedHashMap<>();
    private final WallClockLabels wallClock;
    private boolean displayedRunning;
    private double displayedFactor;
    private final Label footerLabel;
    private final Label footerValueLabel;

    private record AisleNavigationButton(Button button, ControlBounds configuredBounds) { }

    public RuntimeView(PApplet sketch, RuntimeLayout layout, PFont font, RoomMap room, RuntimeSession session, RuntimeClock clock) {
        this.sketch = sketch;
        this.canvasBackground = sketch.loadImage("data/img/ui_background.png");
        this.headerBackground = new HeaderBackground(sketch);
        this.footerBackground = sketch.loadImage("data/img/ui_backgroundFooter.png");
        this.lowerBackground = sketch.loadImage("data/img/ui_backgroundOverview.png");
        this.room = room;
        this.aisle = new AisleSelection(room, SelectedAisleConfig.load(sketch));
        this.session = session;
        this.clock = clock;
        this.layout = layout;
        this.layoutWidth = sketch.width;
        this.layoutHeight = sketch.height;
        var labelCodes = new HashSet<>(Set.of("lblTitle", "lblDataInputMode", "lblDate", "lblTime",
                "lblSimulationTime", "lblSimulation", "lblSimulationValue"));
        labelCodes.addAll(SelectedAisleFooter.LABEL_CODES);
        labelCodes.addAll(GlobalOverviewPanel.labelCodes());
        labelCodes.addAll(TrendsPanel.LABEL_CODES);
        var sharedLabels = SharedLabels.load(sketch, "data/config/labels.json", labelCodes);
        headerTitle = sharedLabels.get("lblTitle");
        headerFont = ResourceManager.createDefaultFont(sketch);
        dataInputModeLabel = sharedLabels.get("lblDataInputMode");
        dataInputModeLabel.setText(HeaderText.dataInputMode(session.definition()));
        dateLabel = sharedLabels.get("lblDate");
        timeLabel = sharedLabels.get("lblTime");
        simulationTimeLabel = sharedLabels.get("lblSimulationTime");
        runningIndicator = loadRunningIndicator(sketch, "data/config/indicators.json");
        for (var label : List.of(headerTitle, dataInputModeLabel, dateLabel, timeLabel, simulationTimeLabel)) {
            headerTextSizes.put(label, label.getStyleConfig().textSize / sketch.height);
        }
        layoutHeaderText();
        wallClock = new WallClockLabels(dateLabel, timeLabel);
        footerLabel = sharedLabels.get("lblSimulation");
        footerValueLabel = sharedLabels.get("lblSimulationValue");
        panelTitles.put(ALERTS, createLabel("ALERTSTitle", "ALERTS", layout.titleBounds(ALERTS), font,
                sketch.height * .0141f, COLOR_WHITE_LABEL, HorizontalAlign.START));
        notifications = new NotificationManager(sketch, overlays);
        NotificationConfigLoader.apply(sketch, "data/config/notifications.json", notifications);
        alertNotifier = new SimulationAlertNotifier(notifications, session.definition().alertPolicy());
        alertsPanel = AlertsPanelUpdater.create(sketch, overlays, input, alertNotifier, notifications,
                panelTitles.get(ALERTS));
        layoutAlerts();
        updateAlerts();
        mapPanel = new RoomMapPanel(sketch, headerFont, room, session, layout, this::select);
        aisleHeader = new SelectedAisleHeader(sketch, headerFont);
        operationRacks = new SelectedAisleRacks(sketch, headerFont);
        operationStrip = new SelectedAisleStrip(sketch, headerFont, session);
        operationFooter = new SelectedAisleFooter(sketch, headerFont, session, sharedLabels);
        aisleNavigation = loadAisleNavigation();
        aisleNavigation.get(0).button().setClickListener(() -> changeAisle(-1));
        aisleNavigation.get(1).button().setClickListener(() -> changeAisle(1));
        layoutAisleControls();
        rackPanel = new RackPanel(sketch, headerFont, room, session);
        coolingPanel = new CoolingRoomPanel(sketch, font, session, layout);
        coolingPanel.setUnmappedFanCount(mapPanel.unmappedFanCount());
        tooltips = new TooltipOverlayController(sketch, overlays);
        rackCoolingPanel = new RackCoolingPanel(sketch, session, room, tooltips);
        input.registerLayer(new TooltipInputLayer(1000, tooltips));
        var lowerOverlay = sketch.loadImage("data/img/ui_overlay.png");
        overviewPanel = new GlobalOverviewPanel(sketch, headerFont, session, sharedLabels, lowerOverlay);
        trendsPanel = new TrendsPanel(sketch, headerFont, session, sharedLabels, lowerOverlay);
        Button play = new Button(sketch, "", playbackBounds(0));
        play.setStyle(new PlaybackButtonStyle(sketch, clock));
        var speedConfig = JsonConfigSupport.loadRequiredObject(sketch, SPEED_BUTTONS_CONFIG, "speed buttons");
        var speedControls = JsonConfigSupport.getRequiredArray(speedConfig, "controls", SPEED_BUTTONS_CONFIG);
        playback.add(play);
        playback.add(speedButton(speedControls, "btnPlayMinus", 1));
        playback.add(speedButton(speedControls, "btnPlayPlus", 2));
        playback.get(0).setClickListener(this::togglePlayback);
        playback.get(1).setClickListener(() -> changePlaybackSpeed(-1));
        playback.get(2).setClickListener(() -> changePlaybackSpeed(1));
        var keyboardIndicators = new ControlConfigLoader(sketch).load("data/config/indicatorsPlay.json");
        keyboardPlayPlus = (Indicator) keyboardIndicators.get("indPlayPlus");
        keyboardPlayMinus = (Indicator) keyboardIndicators.get("indPlayMinus");
        input.registerLayer(new DefaultInputLayer(0) {
            @Override public boolean handlePointerEvent(PointerEvent pointer) {
                if (pointer.getType() == PointerEvent.Type.WHEEL) return false;
                routeDashboardPointer(pointer);
                return true;
            }
        });
        updateStatus();
        mapPanel.refresh();
        select(room.initialRack());
    }

    private List<AisleNavigationButton> loadAisleNavigation() {
        var path = AISLE_NAVIGATION_CONFIG;
        var root = JsonConfigSupport.loadRequiredObject(sketch, path, "aisle navigation");
        var entries = JsonConfigSupport.getRequiredArray(root, "controls", path);
        var loader = new ButtonConfigLoader(sketch, TooltipJsonSupport.readTooltipStyles(sketch, root, path));
        var buttons = new LinkedHashMap<String, AisleNavigationButton>();
        for (int i = 0; i < entries.size(); i++) {
            var config = loader.loadFromJson(entries.getJSONObject(i), path);
            buttons.put(config.getCode(), new AisleNavigationButton(ButtonFactory.create(sketch, config), config.getBounds()));
        }
        return List.of(buttons.get("btnPreviousAisle"), buttons.get("btnNextAisle"));
    }

    private void layoutAisleControls() {
        for (var navigation : aisleNavigation) {
            navigation.button().setBounds(layout.aisleNavigationBounds(navigation.configuredBounds(), layoutWidth, layoutHeight));
        }
        operationFooter.layout(layout.aisleOperation(layoutWidth, layoutHeight).footer(), layoutHeight);
    }
    private void changeAisle(int direction) { aisle.change(direction); refreshSelection(); }
    private void updateAisle() {
        var selected = aisle.selected();
        aisleNavigation.get(0).button().setEnabled(aisle.canPrevious());
        aisleNavigation.get(1).button().setEnabled(aisle.canNext());
        aisleSelectionStatus = "";
        if (selected == null) {
            aisleSelectionStatus = room.hotAisles().isEmpty() ? "No aisles configured"
                    : room.selected() == null ? "Select an aisle" : "No aisle for this rack";
        }
        var snapshot = session.snapshot();
        var group = selected == null ? null : snapshot.operationalSnapshot().findServerGroup(selected.code()).orElse(null);
        aisleHeader.refresh(group, session);
        var cooling = RuntimeMetrics.aisle(selected, session.coolingZones(), snapshot.coolingSnapshot());
        operationStrip.refresh(selected == null ? null : selected.code(), cooling,
                layout.aisleOperation(layoutWidth, layoutHeight).strip());
        operationFooter.refresh(cooling.group());
    }

    private com.cpz.processing.controls.controls.geometry.ControlBounds playbackBounds(int index) {
        return layout.playbackBounds(index, layoutWidth, layoutHeight);
    }

    private Button speedButton(JSONArray controls, String code, int index) {
        for (int i = 0; i < controls.size(); i++) {
            var entry = controls.getJSONObject(i);
            if (!code.equals(entry.getString("code"))) continue;
            var configured = new ButtonConfigLoader(sketch).loadFromJson(entry, SPEED_BUTTONS_CONFIG).getStyle();
            if (configured == null || configured.getRenderer() == null || !"svg".equals(configured.getRenderer().getType())) {
                break;
            }
            var svg = new SvgButtonRenderer(sketch, configured.getRenderer().getPath());
            var style = new ButtonStyleConfig();
            style.baseColor = configured.getBaseColor();
            style.strokeColor = configured.getStrokeColor();
            style.strokeWeight = configured.getStrokeWeight() == null ? 0f : configured.getStrokeWeight();
            style.strokeWeightHover = configured.getStrokeWeightHover() == null ? 0f : configured.getStrokeWeightHover();
            style.disabledAlpha = configured.getDisabledAlpha();
            style.hoverBlendWithWhite = configured.getHoverBlendWithWhite();
            style.pressedBlendWithBlack = configured.getPressedBlendWithBlack();
            var button = new Button(sketch, code, "", playbackBounds(index));
            // Fit the graphic inside the existing centered hit area.
            button.setStyle(new DefaultButtonStyle(style, (app, x, y, width, height, state) -> {
                float side = Math.min(app.height * SPEED_ICON_SIZE, Math.min(width, height));
                svg.render(app, x, y, side, side, state);
            }));
            return button;
        }
        throw new IllegalArgumentException("Missing SVG button " + code + " in " + SPEED_BUTTONS_CONFIG);
    }

    public void handlePlaybackKeyReleased(int keyCode) {
        if (keyCode == SPACE_BAR) togglePlayback();
        else if (keyCode == PLUS) changePlaybackSpeed(1);
        else if (keyCode == MINUS) changePlaybackSpeed(-1);
    }

    private void togglePlayback() {
        clock.toggle();
        updateStatus();
    }

    private void changePlaybackSpeed(int direction) {
        clock.change(direction);
        updateStatus();
    }

    void updateKeyboardPlayIndicators() {
        // CLASSIC highlights by the held character, but changes speed by key code on release.
        keyboardPlayMinus.setOn(sketch.keyPressed && sketch.key == '-' && clock.canDecrease());
        keyboardPlayPlus.setOn(sketch.keyPressed && sketch.key == '+' && clock.canIncrease());
    }

    private void updateStatus() {
        displayedRunning = clock.running();
        displayedFactor = clock.factor();
        footerValueLabel.setText((displayedRunning ? "Running " : "Stopped ")
                + formatFooterSpeed(displayedFactor));
        playback.get(1).setEnabled(clock.canDecrease()); playback.get(2).setEnabled(clock.canIncrease());
        runningIndicator.setOn(displayedRunning);
        simulationTimeLabel.setText(SimulationTimeFormat.daysHoursMinutes(session.snapshot().elapsedSeconds()));
    }

    // Same integer/fractional representation as SimulationManager.formatSimulationSpeedFactor().
    static String formatFooterSpeed(double factor) {
        return factor == Math.rint(factor) ? "x" + (int) factor : "x" + factor;
    }

    private void select(RackLocation location) {
        aisle.selectRack(location);
        refreshSelection();
    }

    private void refreshSelection() {
        operationRacks.setGeometry(aisle.perspective(layout, layoutWidth, layoutHeight));
        updateAisle();
        overviewPanel.invalidateGraphRange(room.selected());
        rackPanel.refresh();
        rackCoolingPanel.refresh();
    }

    public void mouseEvent(MouseEvent event) {
        updateLayoutIfNeeded();
        int x = event.getX(), y = event.getY(), button = event.getButton();
        switch (event.getAction()) {
            case MouseEvent.PRESS -> mouse.mousePressed(x, y, button);
            case MouseEvent.RELEASE -> mouse.mouseReleased(x, y, button);
            case MouseEvent.MOVE -> mouse.mouseMoved(x, y, button);
            case MouseEvent.DRAG -> mouse.mouseDragged(x, y, button);
            case MouseEvent.EXIT -> rackCoolingPanel.cancelPointer();
            case MouseEvent.WHEEL -> mouse.mouseWheel(x, y, button, event.getCount(), event.isShiftDown(), event.isControlDown());
        }
    }

    private void routeDashboardPointer(PointerEvent pointer) {
        boolean wasCooling = coolingPanel.showing();
        coolingPanel.pointer(pointer);
        if (!wasCooling && !coolingPanel.showing()) mapPanel.pointer(pointer);
        rackCoolingPanel.pointer(pointer);
        playback.forEach(button -> button.handlePointerEvent(pointer));
        var target = operationRacks.pointer(pointer);
        if (target != null) select(target);
        for (var navigation : aisleNavigation.reversed()) {
            var button = navigation.button();
            button.handlePointerEvent(pointer);
            // The topmost enabled button owns the press if the configured bounds overlap.
            if (pointer.getType() == PointerEvent.Type.PRESS
                    && button.isEnabled() && button.canConsumePointerEvent(pointer)) break;
        }
    }

    public boolean closeAlertsOnEscape(KeyEvent event) {
        if (event.getKey() != PApplet.ESC || !alertsPanel.isOpen()) return false;
        input.dispatchKeyboard(new KeyboardEvent(KeyboardEvent.Type.PRESS, event.getKey(), event.getKeyCode(),
                event.isShiftDown(), event.isControlDown(), event.isAltDown()));
        return true;
    }

    private void layoutAlerts() {
        var content = layout.contentBounds(ALERTS).resolve(layoutWidth, layoutHeight);
        notifications.setPosition(content.x(), content.y());
        notifications.getStyle().setWidth(content.width());
        alertsPanel.setTriggerBounds(layout.alertTriggerBounds(layoutWidth, layoutHeight));
    }

    private void updateAlerts() {
        alertNotifier.update(session.snapshot().healthSnapshot());
        alertsPanel.update();
    }

    private Label createLabel(String code, String text, ControlBounds bounds,
                              PFont font, float size, int color, HorizontalAlign alignX) {
        Label label = new Label(sketch, "runtime" + code, text, bounds);
        LabelStyleConfig style = new LabelStyleConfig();
        style.font = font;
        style.textSize = size;
        style.textColor = color;
        style.alignX = alignX;
        style.alignY = VerticalAlign.TOP;
        style.lineSpacingMultiplier = 1.3f;
        label.setStyle(new DefaultLabelStyle(style));
        label.setTextSize(com.cpz.processing.controls.controls.geometry.ControlMeasure.relative(size / sketch.height));
        return label;
    }

    static Indicator loadRunningIndicator(PApplet sketch, String path) {
        var root = JsonConfigSupport.loadRequiredObject(sketch, path, "shared indicators");
        var entries = JsonConfigSupport.getRequiredArray(root, "controls", path);
        var loader = new IndicatorConfigLoader(sketch);
        Indicator result = null;
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.getJSONObject(i);
            if (!"indSimulationRunning".equals(entry.getString("code", ""))) continue;
            if (result != null) throw new IllegalArgumentException("Duplicate indSimulationRunning in " + path);
            result = IndicatorFactory.create(sketch, loader.loadFromJson(entry, path));
        }
        if (result == null) throw new IllegalArgumentException("Missing indSimulationRunning in " + path);
        return result;
    }

    private void layoutHeaderText() {
        // Preserve the configured anchors and exact CLASSIC sizes at both reference canvases.
        // Below the narrower reference aspect, fit the text to the shrinking horizontal gaps.
        float scale = Math.min(1f, ((float) layoutWidth / layoutHeight) / (1920f / 1014f));
        headerTextSizes.forEach((label, size) -> label.setTextSize(ControlMeasure.relative(size * scale)));
    }

    private void updateLayoutIfNeeded() {
        if (layoutWidth != sketch.width || layoutHeight != sketch.height) {
            layoutWidth = sketch.width;
            layoutHeight = sketch.height;
            layout = new RuntimeLayout(layoutWidth, layoutHeight);
            panelTitles.forEach((area, title) -> title.setBounds(layout.titleBounds(area)));
            layoutHeaderText();
            layoutAlerts();
            mapPanel.resize(layout);
            for (int i = 0; i < playback.size(); i++) playback.get(i).setBounds(playbackBounds(i));
            layoutAisleControls();
            operationRacks.setGeometry(aisle.perspective(layout, layoutWidth, layoutHeight));
            updateAisle();
            coolingPanel.resize(layout, layoutWidth, layoutHeight);
            coolingPanel.setUnmappedFanCount(mapPanel.unmappedFanCount());
            rackCoolingPanel.resize();
            overviewPanel.resize();
            overviewPanel.invalidateGraphRange(room.selected());
        }
    }

    public void draw() {
        updateLayoutIfNeeded();
        wallClock.update();
        if (clock.poll()) {
            session.step();
            updateAlerts();
            mapPanel.refresh();
            updateStatus();
            updateAisle();
            rackPanel.refresh();
            rackCoolingPanel.refresh();
            overviewPanel.refresh();
            overviewPanel.invalidateGraphRange(room.selected());
        } else if (displayedRunning != clock.running() || displayedFactor != clock.factor()) {
            updateStatus();
        }
        sketch.background(COLOR_BACKGROUND);
        sketch.pushStyle();
        sketch.imageMode(PApplet.CORNER);
        sketch.noTint();
        sketch.image(canvasBackground, 0, 0, sketch.width, sketch.height);
        sketch.popStyle();
        sketch.pushStyle();
        sketch.imageMode(PApplet.CORNER);
        sketch.noTint();
        sketch.image(lowerBackground, 0, 0, sketch.width, sketch.height);
        headerBackground.draw();
        sketch.image(footerBackground, 0, 0, sketch.width, sketch.height);
        sketch.popStyle();
        sketch.pushStyle();
        sketch.textFont(headerFont);
        headerTitle.draw();
        dataInputModeLabel.draw();
        dateLabel.draw();
        timeLabel.draw();
        simulationTimeLabel.draw();
        runningIndicator.draw();
        sketch.popStyle();
        panelTitles.values().forEach(Label::draw);
        footerLabel.draw();
        footerValueLabel.draw();
        mapPanel.draw(layout, coolingPanel.showing(), aisle.selected());
        coolingPanel.draw();
        aisleHeader.draw(layout.resolve(SELECTED_AISLE, layoutWidth, layoutHeight), aisle.columnName(), aisleSelectionStatus);
        aisleNavigation.forEach(navigation -> navigation.button().draw());
        var maximumRack = aisleHeader.metrics().maximumLocation().map(location -> location.rackLocation()).orElse(null);
        var operation = layout.aisleOperation(layoutWidth, layoutHeight);
        operationRacks.draw(session.snapshot().operationalSnapshot(), session.range(), room.selected(),
                maximumRack, aisleHeader.maximumColor());
        operationStrip.draw(operation.strip());
        operationFooter.draw(operation);
        rackPanel.draw(layout.resolve(SELECTED_RACK, layoutWidth, layoutHeight));
        rackCoolingPanel.draw();
        overviewPanel.draw(layout);
        trendsPanel.draw(layout, room.selected(), overviewPanel.temperatureRange());
        playback.forEach(Button::draw);
        updateKeyboardPlayIndicators();
        keyboardPlayMinus.draw();
        keyboardPlayPlus.draw();
        alertsPanel.drawTrigger();
        overlays.getActiveOverlays().forEach(overlay -> overlay.getRender().run());
    }

    @Override public void close() {
        alertsPanel.close();
        tooltips.dispose();
        notifications.dispose();
    }
}
