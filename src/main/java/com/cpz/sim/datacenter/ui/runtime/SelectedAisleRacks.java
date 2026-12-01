package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.core.input.PointerEvent;
import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.sim.datacenter.snapshot.DatacenterOperationalSnapshot;
import com.cpz.sim.datacenter.ui.simulation.TemperatureRange;
import com.cpz.utils.color.Colors;
import processing.core.PApplet;
import processing.core.PFont;

import static com.cpz.sim.datacenter.ui.util.Constants.COLOR_BLUE_LABEL;
import static com.cpz.sim.datacenter.ui.util.Constants.COLOR_WHITE_LABEL;

/** Draws and handles pointer input for the operation view's projected racks. */
final class SelectedAisleRacks {
    private static final int RACK_BASE = 0xff061d2a;
    private static final int EDGE = 0xff55748e;
    private static final int SELECTED = 0xff8ddcff;
    private static final int MAXIMUM = 0xffffe477;
    private static final int SIDE_AIR = 0xff5cb4c6;
    private static final int FLOOR_AIR = 0xfff1e9e3;
    private static final int ARROW_STROKE = 0x80061d2a;

    private final PApplet sketch;
    private final PFont font;
    private AislePerspective geometry = AislePerspective.EMPTY;
    private RackLocation hovered, pressed;

    SelectedAisleRacks(PApplet sketch, PFont font) {
        this.sketch = sketch;
        this.font = font;
    }

    void setGeometry(AislePerspective geometry) {
        this.geometry = geometry;
        resetPointer();
    }

    void resetPointer() {
        hovered = null;
        pressed = null;
    }

    RackLocation pointer(PointerEvent pointer) {
        hovered = geometry.rackAt(pointer.getX(), pointer.getY());
        if (pointer.getType() == PointerEvent.Type.PRESS) pressed = hovered;
        if (pointer.getType() != PointerEvent.Type.RELEASE) return null;
        var target = pressed;
        pressed = null;
        return target != null && target.equals(hovered) ? target : null;
    }

    void draw(DatacenterOperationalSnapshot snapshot, TemperatureRange range, RackLocation selected,
              RackLocation maximum) {
        if (geometry.floor() == null) return;
        float scale = sketch.height / 1014f;
        sketch.pushStyle();
        sketch.strokeWeight(scale);
        drawFloor(snapshot, range);
        drawUnavailableBank();
        sketch.textFont(font);
        sketch.textAlign(PApplet.CENTER, PApplet.CENTER);
        AislePerspective.Rack selectedRack = null;
        for (var rack : geometry.racks()) {
            var location = rack.location();
            if (location.equals(selected)) selectedRack = rack;
            int color = RackDisplay.color(snapshot.racks().get(location), range);
            sketch.stroke(location.equals(hovered) ? COLOR_BLUE_LABEL : EDGE);
            sketch.fill(Colors.lerpColor(RACK_BASE, color, .76f));
            draw(rack.top());
            sketch.fill(Colors.lerpColor(RACK_BASE, color, .40f));
            draw(rack.side());
            sketch.fill(Colors.lerpColor(RACK_BASE, color, .49f));
            draw(rack.front());
            drawRackLabels(rack, location.equals(maximum), scale);
        }
        sketch.noStroke();
        sketch.fill(SIDE_AIR);
        geometry.sideArrows().forEach(this::drawArrow);
        sketch.fill(FLOOR_AIR);
        //sketch.stroke(RACK_BASE);
        sketch.stroke(ARROW_STROKE);
        sketch.strokeWeight(scale);
        geometry.floorArrows().forEach(this::drawArrow);
        sketch.noStroke();
        geometry.columns().forEach(label -> drawLabel(label, COLOR_BLUE_LABEL, 14 * scale));
        for (var label : geometry.rows()) {
            var edge = label.rackEdge();
            var anchor = label.textAnchor();
            sketch.textAlign(anchor.x() < edge.x() ? PApplet.RIGHT : PApplet.LEFT, PApplet.CENTER);
            drawLabel(label.text(), anchor, label.width(), label.height(), COLOR_WHITE_LABEL, 13 * scale);
        }
        // Keep the entire top outline above the neighboring faces.
        if (selectedRack != null) {
            sketch.noFill();
            sketch.stroke(SELECTED);
            sketch.strokeWeight(2 * scale);
            draw(selectedRack.top());
        }
        sketch.popStyle();
    }

    private void drawArrow(AislePerspective.Arrow arrow) {
        var tail = arrow.tail();
        var tip = arrow.tip();
        var shoulder = tail.interpolate(tip, .62f);
        float dx = tip.x() - tail.x();
        float dy = tip.y() - tail.y();
        float halfWidthPerUnit = arrow.headWidth() / (2 * PApplet.mag(dx, dy));
        float headX = -dy * halfWidthPerUnit;
        float headY = dx * halfWidthPerUnit;
        float shaftX = headX * .36f;
        float shaftY = headY * .36f;
        sketch.beginShape();
        sketch.vertex(tail.x() + shaftX, tail.y() + shaftY);
        sketch.vertex(shoulder.x() + shaftX, shoulder.y() + shaftY);
        sketch.vertex(shoulder.x() + headX, shoulder.y() + headY);
        sketch.vertex(tip.x(), tip.y());
        sketch.vertex(shoulder.x() - headX, shoulder.y() - headY);
        sketch.vertex(shoulder.x() - shaftX, shoulder.y() - shaftY);
        sketch.vertex(tail.x() - shaftX, tail.y() - shaftY);
        sketch.endShape(PApplet.CLOSE);
    }

    private void drawUnavailableBank() {
        var bank = geometry.unavailableBank();
        if (bank == null) return;
        sketch.noStroke();
        sketch.fill(0xff101010);
        draw(bank.side());
        sketch.fill(0xff1d1d1d);
        draw(bank.front());
        sketch.stroke(0xff2c2c2c);
        sketch.fill(0xff1d1d1d);
        bank.topBands().forEach(this::draw);
    }

    private void drawFloor(DatacenterOperationalSnapshot snapshot, TemperatureRange range) {
        var floor = geometry.floor();
        sketch.noStroke();
        sketch.fill(0xff0a232d);
        draw(floor);
        for (var strip : AisleFloorGradient.strips(geometry, snapshot.racks(), range)) {
            sketch.beginShape(PApplet.TRIANGLE_STRIP);
            for (var stop : strip) {
                var left = floor.a().interpolate(floor.d(), stop.depth());
                var right = floor.b().interpolate(floor.c(), stop.depth());
                sketch.fill(stop.color());
                sketch.vertex(left.x(), left.y());
                sketch.vertex(right.x(), right.y());
            }
            sketch.endShape();
        }
        sketch.noFill();
        sketch.stroke(0xff2f4452);
        draw(floor);
    }

    private void drawRackLabels(AislePerspective.Rack rack, boolean maximum, float scale) {
        String code = rack.location().rackCode().value();
        boolean showCode = !code.equals(rack.model().row());
        var top = rack.top();
        var outer = top.a().interpolate(top.d(), .5f);
        var inner = top.b().interpolate(top.c(), .5f);
        float width = Math.abs(inner.x() - outer.x());
        float height = top.d().y() - top.a().y();
        if (showCode) {
            var center = outer.interpolate(inner, maximum ? .36f : .5f);
            drawLabel(new AislePerspective.Label(code, center, width * (maximum ? .65f : .9f), height),
                    COLOR_WHITE_LABEL, 11 * scale);
        }
        if (maximum) {
            var center = outer.interpolate(inner, showCode ? .82f : .5f);
            drawLabel(new AislePerspective.Label("*", center, width * .30f, height), MAXIMUM, 17 * scale);
        }
    }

    private void drawLabel(AislePerspective.Label label, int color, float maxSize) {
        drawLabel(label.text(), label.center(), label.width(), label.height(), color, maxSize);
    }

    private void drawLabel(String text, AislePerspective.Point anchor, float maxWidth, float bandHeight,
                           int color, float maxSize) {
        float size = Math.min(maxSize, bandHeight * .76f);
        sketch.fill(color);
        sketch.textSize(size);
        float width = sketch.textWidth(text);
        if (width > maxWidth) sketch.textSize(size * maxWidth / width);
        sketch.text(text, anchor.x(), anchor.y());
    }

    private void draw(AislePerspective.Quad quad) {
        sketch.quad(quad.a().x(), quad.a().y(), quad.b().x(), quad.b().y(),
                quad.c().x(), quad.c().y(), quad.d().x(), quad.d().y());
    }
}
