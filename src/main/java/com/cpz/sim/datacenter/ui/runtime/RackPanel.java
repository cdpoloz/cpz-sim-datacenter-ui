package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.geometry.ResolvedBounds;
import com.cpz.processing.controls.controls.label.config.LabelConfigLoader;
import com.cpz.processing.controls.core.util.JsonConfigSupport;
import com.cpz.sim.datacenter.health.ServerAlertPolicy;
import com.cpz.sim.datacenter.health.ServerAlertReason;
import com.cpz.sim.datacenter.model.HardwareStatus;
import com.cpz.sim.datacenter.model.ServerRole;
import com.cpz.sim.datacenter.ui.simulation.TemperatureRange;
import com.cpz.sim.datacenter.ui.ui.HealthPresentation;
import com.cpz.sim.datacenter.ui.ui.RackTablePresentation;
import com.cpz.sim.datacenter.ui.ui.RackTablePresentation.Status;
import processing.core.PApplet;
import processing.core.PFont;
import processing.core.PImage;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.cpz.sim.datacenter.ui.util.Constants.*;

/** CLASSIC rack artwork, populated with the selected rack's runtime snapshot. */
final class RackPanel {
    // Crop in the 3840 × 1986 CLASSIC PNG. All interior coordinates are relative to this crop.
    static final int ART_LEFT = 2690;
    static final int ART_WIDTH = 1016;
    private static final int ART_TOP = 154;
    private static final int ART_HEIGHT = 1095;
    private static final int FRAME_COLOR = 0xff799eba;
    private static final int MISSING_BORDER = 0xffffd166;
    // The CLASSIC foreground's "pointers" group has 50% opacity and a 0.5-unit stroke.
    private static final int SLOT_LINK_COLOR = 0x60f2ece8;
    private static final float SLOT_LINK_STROKE = 2f;
    private static final float SLOT_TOP_OFFSET = .10f, SLOT_BOTTOM_OFFSET = .90f;
    private static final CabinetFace LEFT_FACE = new CabinetFace(47, 157, 229, 182, 806, 860);
    private static final CabinetFace RIGHT_FACE = new CabinetFace(209, 280, 182, 213, 854, 805);
    private static final int TABLE_LEFT = 324, TABLE_RIGHT = 983, SLOT_DIVIDER = 403;
    private static final int ROWS_TOP = 161, ROWS_BOTTOM = 936;
    private static final int CLASSIC_ROWS = 12;
    // The exported grid has a 65.026-unit pitch, also used by the CLASSIC text and icons.
    private static final float CLASSIC_PITCH = 65.026f;
    private static final float ROW_FILL = (ROWS_BOTTOM - ROWS_TOP - (CLASSIC_ROWS - 1) * CLASSIC_PITCH) / CLASSIC_PITCH;
    private static final List<String> HEADER_LABELS = List.of("lblSelectedRackSlot", "lblSelectedRackTemperature",
            "lblSelectedRackLoad", "lblSelectedRackPower", "lblSelectedRackStatus");
    private static final List<String> VALUE_LABELS = List.of("lblSlot01", "lblSlotTemperature01",
            "lblSlotLoad01", "lblSlotPower01");
    private static final int[] COLUMN_TEXT_WIDTHS = {70, 132, 132, 132, 120};

    private record TextAnchor(float x, float top, float size) { }

    record RowBand(float top, float height) {
        float centerY() { return top + height / 2; }
    }

    private record CabinetFace(float left, float right, float topLeft, float topRight,
                               float bottomLeft, float bottomRight) {
        float leftY(float position) { return PApplet.lerp(topLeft, bottomLeft, position); }
        float rightY(float position) { return PApplet.lerp(topRight, bottomRight, position); }
        float centerX() { return (left + right) / 2; }
        float centerY(float position) { return (leftY(position) + rightY(position)) / 2; }
    }
    private record Slot(String code, String temperature, String load, String power, Status status,
                        int thermalColor, int thermalBorder, int temperatureColor, int loadColor, boolean ai) { }

    private final PApplet sketch;
    private final PFont font;
    private final RoomMap room;
    private final RuntimeSession session;
    private final PImage frame;
    private final PImage cabinet;
    private final PImage classicGrid;
    private final List<TextAnchor> headerAnchors, valueAnchors;
    private final RackSlotIndicators slotIndicators;
    private final RackTablePresentation.Headings headings;
    private final ServerAlertPolicy alertPolicy;
    private List<Slot> slots = List.of();
    private String rackCode, average, rackLoad, power;
    private int averageColor;

    RackPanel(PApplet sketch, PFont font, RoomMap room, RuntimeSession session) {
        this.sketch = sketch;
        this.font = font;
        this.room = room;
        this.session = session;
        var source = sketch.loadImage("data/img/ui_backgroundSelectedRack.png");
        frame = source.get(ART_LEFT, ART_TOP, ART_WIDTH, ART_HEIGHT);
        cabinet = frame.get(28, 142, 270, 793);
        classicGrid = frame.get(TABLE_LEFT, ROWS_TOP, TABLE_RIGHT - TABLE_LEFT, ROWS_BOTTOM - ROWS_TOP);
        // Clear the shell and the fixed twelve-row grid so both can follow the active view.
        clear(28, 142, TABLE_RIGHT, ROWS_BOTTOM);
        clear(852, 1052, 947, 1074); // CLASSIC power gauge backing
        var anchors = loadTableAnchors(sketch);
        headerAnchors = HEADER_LABELS.stream().map(anchors::get).toList();
        valueAnchors = VALUE_LABELS.stream().map(anchors::get).toList();
        slotIndicators = new RackSlotIndicators(sketch);
        headings = RackTablePresentation.headings(session.definition());
        alertPolicy = HealthPresentation.alertPolicy(session.definition());
        refresh();
    }

    private static Map<String, TextAnchor> loadTableAnchors(PApplet sketch) {
        String path = "data/config/labels.json";
        var root = JsonConfigSupport.loadRequiredObject(sketch, path, "rack table labels");
        var entries = JsonConfigSupport.getRequiredArray(root, "controls", path);
        var loader = new LabelConfigLoader(sketch);
        var anchors = new HashMap<String, TextAnchor>();
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.getJSONObject(i);
            String code = entry.getString("code");
            if (HEADER_LABELS.contains(code) || VALUE_LABELS.contains(code)) {
                var config = loader.loadFromJson(entry, path);
                var bounds = config.getBounds().resolve(3840, 1986);
                anchors.put(code, new TextAnchor(bounds.x() + bounds.width() / 2 - ART_LEFT,
                        bounds.y() - ART_TOP, config.getTextSizeMeasure().resolve(1986)));
            }
        }
        if (anchors.size() != HEADER_LABELS.size() + VALUE_LABELS.size()) {
            throw new IllegalArgumentException("Missing CLASSIC rack table labels in " + path);
        }
        return anchors;
    }

    private void clear(int left, int top, int right, int bottom) {
        frame.loadPixels();
        int fill = frame.pixels[100 * ART_WIDTH + 30];
        for (int y = top; y < bottom; y++) {
            Arrays.fill(frame.pixels, y * ART_WIDTH + left, y * ART_WIDTH + right, fill);
        }
        frame.updatePixels();
    }

    void refresh() {
        var selected = room.selected();
        rackCode = selected == null ? "--" : selected.code();
        var rack = room.racks().stream().filter(r -> r.location().equals(selected)).findFirst();
        if (rack.isEmpty()) {
            slots = List.of();
            average = rackLoad = power = "--";
            averageColor = COLOR_WHITE_LABEL;
            return;
        }

        var data = RackDetail.project(rack.orElseThrow(), session.serverRoles(), session.snapshot());
        slots = data.rows().stream().map(this::slot).toList();
        var summary = data.summary();
        boolean online = summary != null && summary.hasOnlineServers();
        average = online ? temperature(summary.averageOnlineTemperatureCelsius()) : "--";
        averageColor = online ? COLOR_YELLOW_LABEL : COLOR_WHITE_LABEL;
        rackLoad = online ? percentage(summary.averageOnlineUtilization()) : "--";
        power = summary == null ? "--" : session.formatRackPower(summary.currentPowerWatts());
    }

    private Slot slot(RackDetail.Row row) {
        var health = row.health();
        Status status = RackTablePresentation.status(row.installed(), health, alertPolicy);
        if (!row.installed()) {
            return new Slot(row.location().slot(), "--", "--", "--", status,
                    COLOR_EMPTY_RACK, FRAME_COLOR, COLOR_WHITE_LABEL, COLOR_WHITE_LABEL, false);
        }
        double t = row.temperature() == null ? Double.NaN : row.temperature().temperatureCelsius();
        double load = row.energy() == null ? Double.NaN : row.energy().utilization();
        double watts = row.energy() == null ? Double.NaN : row.energy().currentPowerWatts();
        boolean thermalAlert = health != null && (HealthPresentation.isThermalShutdown(health)
                || health.hasAlertReason(ServerAlertReason.HIGH_TEMPERATURE));
        int tColor = Double.isFinite(t) ? temperatureColor(t, thermalAlert) : COLOR_WHITE_LABEL;
        int loadColor = health != null && health.hasAlertReason(ServerAlertReason.HIGH_UTILIZATION)
                ? COLOR_MAGENTA_LABEL : COLOR_BLUE_LABEL;
        return new Slot(row.location().slot(), temperature(t), percentage(load), session.formatRackPower(watts), status,
                indicatorColor(row, session.range()), missingTemperature(row) ? MISSING_BORDER : FRAME_COLOR,
                tColor, loadColor, row.role() == ServerRole.AI);
    }

    static RowBand rowBand(int index, int count) {
        float step = (ROWS_BOTTOM - ROWS_TOP) / (count - 1 + ROW_FILL);
        return new RowBand(ROWS_TOP + index * step, step * ROW_FILL);
    }

    void draw(ResolvedBounds panel) {
        sketch.pushStyle();
        sketch.pushMatrix();
        sketch.translate(panel.x(), panel.y());
        sketch.scale(panel.width() / ART_WIDTH, panel.height() / ART_HEIGHT);
        sketch.imageMode(PApplet.CORNER);
        sketch.noTint();
        sketch.image(frame, 0, 0);
        sketch.textFont(font);
        sketch.textAlign(PApplet.LEFT, PApplet.CENTER);
        text("SELECTED RACK", 79, 41, 28, 690, COLOR_WHITE_LABEL);
        sketch.textAlign(PApplet.CENTER, PApplet.CENTER);
        text(rackCode, 911, 41, 26, 132, COLOR_BLUE_LABEL);
        drawSlots();
        sketch.textAlign(PApplet.RIGHT, PApplet.CENTER);
        text(RackTablePresentation.INFERRED_LEGEND, TABLE_RIGHT, 965, 21, 240, COLOR_WHITE_LABEL);
        sketch.textAlign(PApplet.CENTER, PApplet.CENTER);
        metric("SERVER AVG", 194, average, averageColor);
        metric("RACK LOAD", 507, rackLoad, COLOR_BLUE_LABEL);
        metric("IT POWER", 822, power, COLOR_WHITE_LABEL);
        drawSlotLinks();
        sketch.popMatrix();
        sketch.popStyle();
    }

    private void drawSlots() {
        if (slots.isEmpty()) {
            text(room.selected() == null ? "Select a rack" : "No slots",
                    ART_WIDTH / 2f, 520, 25, 800, COLOR_WHITE_LABEL);
            return;
        }
        sketch.image(cabinet, 28, 142);
        sketch.pushStyle();
        sketch.strokeCap(PApplet.ROUND);
        for (int i = 0; i < slots.size(); i++) {
            drawSlotFaces(slots.get(i), i, slots.size());
        }
        sketch.popStyle();
        boolean classicCapacity = slots.size() == CLASSIC_ROWS;
        if (classicCapacity) sketch.image(classicGrid, TABLE_LEFT, ROWS_TOP);
        sketch.rectMode(PApplet.CORNER);
        sketch.textAlign(PApplet.CENTER, PApplet.TOP);
        heading("SLOT", 0);
        heading(headings.temperature(), 1);
        heading(headings.load(), 2);
        heading(headings.power(), 3);
        heading("STATUS", 4);
        for (int i = 0; i < slots.size(); i++) {
            var slot = slots.get(i);
            var band = rowBand(i, slots.size());
            if (!classicCapacity) drawRowBorder(band);
            cell(slot.code(), 0, band, COLOR_WHITE_LABEL);
            cell(slot.temperature(), 1, band, slot.temperatureColor());
            cell(slot.load(), 2, band, slot.loadColor());
            cell(slot.power(), 3, band, COLOR_WHITE_LABEL);
            slotIndicators.draw(slot.status(), slot.ai(), band.centerY(), band.height());
        }
    }

    private void drawRowBorder(RowBand band) {
        sketch.noFill();
        sketch.stroke(FRAME_COLOR);
        float weight = Math.min(3, band.height() / 4);
        float inset = weight / 2;
        sketch.strokeWeight(weight);
        sketch.rect(TABLE_LEFT + inset, band.top() + inset, TABLE_RIGHT - TABLE_LEFT - weight,
                band.height() - weight, weight);
        sketch.line(SLOT_DIVIDER, band.top() + inset, SLOT_DIVIDER, band.top() + band.height() - inset);
    }

    private void drawSlotFaces(Slot slot, int index, int count) {
        // Fill the two inner faces of the reused cabinet. Both follow the configured slot order.
        float top = (index + SLOT_TOP_OFFSET) / count, bottom = (index + SLOT_BOTTOM_OFFSET) / count;
        sketch.fill(slot.thermalColor());
        sketch.stroke(slot.thermalBorder());
        sketch.strokeWeight(slot.thermalBorder() == MISSING_BORDER ? 2 : 1);
        face(LEFT_FACE, top, bottom);
        face(RIGHT_FACE, top, bottom);
    }

    private void drawSlotLinks() {
        sketch.strokeCap(PApplet.ROUND);
        sketch.stroke(SLOT_LINK_COLOR);
        sketch.strokeWeight(SLOT_LINK_STROKE);
        int count = slots.size();
        for (int index = 0; index < count; index++) {
            float top = (index + SLOT_TOP_OFFSET) / count, bottom = (index + SLOT_BOTTOM_OFFSET) / count;
            float center = (top + bottom) / 2;
            sketch.line(RIGHT_FACE.centerX(), RIGHT_FACE.centerY(center), TABLE_LEFT, rowBand(index, count).centerY());
        }
    }

    private void face(CabinetFace face, float top, float bottom) {
        sketch.quad(face.left(), face.leftY(top), face.right(), face.rightY(top),
                face.right(), face.rightY(bottom), face.left(), face.leftY(bottom));
    }

    private void heading(String value, int column) {
        var anchor = headerAnchors.get(column);
        text(value, anchor.x(), anchor.top(), anchor.size(), COLUMN_TEXT_WIDTHS[column], COLOR_WHITE_LABEL);
    }

    private void cell(String value, int column, RowBand band, int color) {
        var anchor = valueAnchors.get(column);
        float referenceHeight = CLASSIC_PITCH * ROW_FILL;
        float scale = Math.min(1, band.height() / referenceHeight);
        float offset = anchor.top() - ROWS_TOP - referenceHeight / 2;
        float top = band.centerY() + offset * scale;
        text(value, anchor.x(), top, anchor.size() * scale, COLUMN_TEXT_WIDTHS[column], color);
    }

    private void metric(String label, int x, String value, int color) {
        text(label, x, 1019, 20, 280, COLOR_WHITE_LABEL);
        text(value, x, 1058, 41, 280, color);
    }

    private void text(String text, float x, float y, float size, int maxWidth, int color) {
        sketch.fill(color);
        sketch.textSize(size);
        float width = sketch.textWidth(text);
        if (width > maxWidth) sketch.textSize(size * maxWidth / width);
        sketch.text(text, x, y);
    }

    private static boolean missingTemperature(RackDetail.Row row) {
        return row.installed() && (row.temperature() == null || !Double.isFinite(row.temperature().temperatureCelsius()));
    }

    static int indicatorColor(RackDetail.Row row, TemperatureRange range) {
        if (!row.installed()) return COLOR_EMPTY_RACK;
        if (missingTemperature(row)) return RackDisplay.UNAVAILABLE;
        if (row.health() != null && row.health().status() == HardwareStatus.OFFLINE) return RackDisplay.OFFLINE;
        return RackDisplay.thermalColor(row.temperature().temperatureCelsius(), range);
    }

    private int temperatureColor(double celsius, boolean alert) {
        if (alert) return COLOR_MAGENTA_LABEL;
        return session.rackTemperatureWarning(celsius) ? COLOR_YELLOW_LABEL : COLOR_GREEN_LABEL;
    }

    private String temperature(double celsius) {
        return Double.isFinite(celsius) ? session.formatTemperature(celsius) : "--";
    }

    private String percentage(double fraction) {
        return Double.isFinite(fraction) ? session.formatPercentage(fraction) : "--";
    }
}
