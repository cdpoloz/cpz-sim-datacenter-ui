package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.geometry.ControlBounds;
import com.cpz.processing.controls.controls.geometry.ControlMeasure;
import com.cpz.processing.controls.controls.geometry.ResolvedBounds;
import java.util.EnumMap;
import java.util.Map;

/** Relative control geometry: x against width; y, width and height against height. */
public final class RuntimeLayout {
    public enum Area { HEADER, ROOM, SELECTED_AISLE, SELECTED_RACK, SUMMARY, TRENDS, ALERTS, FOOTER }
    private static final float GAP = .016f;
    // CLASSIC's room inset leaves clearance inside the outer frame (x ≈ 87 and 3754).
    private static final float BODY_INSET = 108f / 3840;
    // Design-space bounds from the alpha extent, dividers and frames of ui_backgroundOverview.png.
    static final int LOWER_TOP = 1275, LOWER_BOTTOM = 1785;
    static final int OVERVIEW_LEFT = 108, OVERVIEW_RIGHT = 1745;
    private static final int TRENDS_LEFT = 1758, TRENDS_RIGHT = 3058;
    private static final int ALERTS_LEFT = 3074, ALERTS_RIGHT = 3679;
    // The Inkscape frame starts 9 px farther left at a canvas height of 1011 px.
    private static final float AISLE_LEFT_SHIFT = 9f / 1011;
    // The Inkscape frame is about 945 design units wide in the original 1000-unit slot.
    private static final float AISLE_FRAME_WIDTH_SCALE = .946f;
    private static final float AISLE_PERSPECTIVE_END = .729f;
    // Keep the strip at 67.5% of the original slot as the frame narrows.
    private static final float AISLE_STRIP_START = .675f / AISLE_FRAME_WIDTH_SCALE;
    private static final float AISLE_BODY_BOTTOM = .907f;
    private final Map<Area, ControlBounds> areas = new EnumMap<>(Area.class);
    private final Map<Area, ControlBounds> titles = new EnumMap<>(Area.class);
    private final Map<Area, ControlBounds> contents = new EnumMap<>(Area.class);

    record AisleOperation(ResolvedBounds perspective, ResolvedBounds strip, ResolvedBounds footer) { }

    public RuntimeLayout(float width, float height) {
        float aspect = width / height;
        // Keep body panels inside the full-canvas frame, including on a wide desktop.
        float usable = Math.min(aspect * (1 - 2 * BODY_INSET), 1.98f);
        float left = (aspect - usable) / 2;
        float row = usable - 2 * GAP;
        float headerWidth = Math.min(usable, 1f);
        float headerLeft = (aspect - headerWidth) / 2;
        put(Area.HEADER, headerLeft, GAP, headerWidth, 130f / 1986 - GAP, aspect);
        areas.put(Area.ROOM, RoomMapArtwork.panelBounds(aspect));
        titles.put(Area.ROOM, RoomMapArtwork.bounds(aspect, 137, 173, 1675, 226));
        contents.put(Area.ROOM, RoomMapArtwork.bounds(aspect, 206, 399, 1664, 1076));
        float rackSlotLeft = left + row * .73f + 2 * GAP;
        var room = resolve(Area.ROOM, aspect, 1);
        float aisleSlotLeft = room.x() + room.width() + GAP;
        float aisleWidth = (rackSlotLeft - GAP - aisleSlotLeft) * AISLE_FRAME_WIDTH_SCALE;
        float aisleLeft = aisleSlotLeft - AISLE_LEFT_SHIFT;
        put(Area.SELECTED_AISLE, aisleLeft, room.y(), aisleWidth, room.height(), aspect);
        var aisle = resolve(Area.SELECTED_AISLE, aspect, 1);
        // Keep the CLASSIC horizontal anchors and share the aisle's vertical edges.
        put(Area.SELECTED_RACK, aspect * RackPanel.ART_LEFT / 3840,
                aisle.y(), aspect * RackPanel.ART_WIDTH / 3840, aisle.height(), aspect);
        float rackGridTop = SelectedAisleHeader.rackGridTop(room.y(), room.height());
        contents.put(Area.SELECTED_AISLE, relative(aisleLeft + GAP, rackGridTop,
                aisleWidth - 2 * GAP, room.y() + room.height() - GAP - rackGridTop, aspect));
        areas.put(Area.SUMMARY, RoomMapArtwork.bounds(aspect, OVERVIEW_LEFT, LOWER_TOP, OVERVIEW_RIGHT, LOWER_BOTTOM));
        areas.put(Area.TRENDS, RoomMapArtwork.bounds(aspect, TRENDS_LEFT, LOWER_TOP, TRENDS_RIGHT, LOWER_BOTTOM));
        areas.put(Area.ALERTS, RoomMapArtwork.bounds(aspect, ALERTS_LEFT, LOWER_TOP, ALERTS_RIGHT, LOWER_BOTTOM));
        titles.put(Area.SUMMARY, RoomMapArtwork.bounds(aspect, 194, 1305, OVERVIEW_RIGHT - 1, 1351));
        contents.put(Area.SUMMARY, RoomMapArtwork.bounds(aspect, 136, 1374, OVERVIEW_RIGHT - 1, 1762));
        titles.put(Area.TRENDS, RoomMapArtwork.bounds(aspect, 1813, 1305, 3040, 1351));
        titles.put(Area.ALERTS, RoomMapArtwork.bounds(aspect, 3126, 1305, 3661, 1351));
        contents.put(Area.TRENDS, RoomMapArtwork.bounds(aspect, 1792, 1396, 3024, 1738));
        contents.put(Area.ALERTS, RoomMapArtwork.bounds(aspect, 3104, 1396, 3649, 1738));
        // Full-canvas footer artwork: normalized bounds from ui.svg/footerFondo.
        put(Area.FOOTER, .032f * aspect, .913f, .936f * aspect, .070f, aspect);
        contents.put(Area.FOOTER, ControlBounds.relative(.853f, .921f, .110f * aspect, .052f));
    }

    private void put(Area area, float x, float y, float w, float h, float aspect) {
        areas.put(area, relative(x, y, w, h, aspect));
        boolean inline = area == Area.HEADER || area == Area.FOOTER;
        titles.put(area, relative(x + GAP, y + GAP * .55f,
                (inline ? w * .52f : w) - 2 * GAP, GAP * 1.8f, aspect));
        contents.put(area, inline
                ? relative(x + w * .55f, y + GAP * .55f, w * .45f - GAP, GAP * 1.8f, aspect)
                : relative(x + GAP, y + GAP * 3.4f, w - 2 * GAP, h - GAP * 4.4f, aspect));
    }
    private static ControlBounds relative(float xHeight, float y, float w, float h, float aspect) {
        return ControlBounds.relative(xHeight / aspect, y, w, h);
    }
    /** CLASSIC anchors from toggles.json/buttonsPlay.json, scaled with the PNG.
     * Keep icons square even when the design canvas is scaled non-uniformly.
     * These bounds drive both drawing and pointer hit testing.
     */
    public ControlBounds playbackBounds(int index, float width, float height) {
        float[] x = {.8666768229f, .9356007813f, .9527882813f};
        float y = index == 0 ? .9471873112f : .9461797583f;
        float size = (index == 0 ? 50f : 46f) * Math.min(width / 3840f, height / 1986f);
        return ControlBounds.relative(x[index], y, size / height, size / height);
    }

    static float lowerControlScale(float width, float height) {
        return Math.min(1f, (width / height) / (1920f / 1014f));
    }

    public float spacing(float height) { return GAP * height; }
    public ControlBounds bounds(Area area) { return areas.get(area); }
    public ControlBounds titleBounds(Area area) { return titles.get(area); }
    public ControlBounds contentBounds(Area area) { return contents.get(area); }

    ControlBounds aisleNavigationBounds(ControlBounds configured, int width, int height) {
        return configured.withPosition(
                ControlMeasure.absolute(configured.x().resolve(width) - AISLE_LEFT_SHIFT * height), configured.y());
    }

    AisleOperation aisleOperation(float width, float height) {
        var panel = resolve(Area.SELECTED_AISLE, width, height);
        float perspectiveEnd = panel.x() + panel.width() * AISLE_PERSPECTIVE_END;
        float stripX = panel.x() + panel.width() * AISLE_STRIP_START;
        float top = SelectedAisleHeader.rackGridTop(panel.y(), panel.height());
        float footerTop = panel.y() + panel.height() * AISLE_BODY_BOTTOM;
        float bodyHeight = footerTop - top;
        float inset = panel.width() * .035f;
        return new AisleOperation(
                new ResolvedBounds(panel.x() + inset, top, perspectiveEnd - panel.x() - 2 * inset, bodyHeight),
                new ResolvedBounds(stripX, top, panel.x() + panel.width() - stripX, bodyHeight),
                new ResolvedBounds(panel.x() + inset, footerTop, panel.width() - 2 * inset,
                        panel.height() * (1 - AISLE_BODY_BOTTOM)));
    }

    public ControlBounds alertTriggerBounds(float width, float height) {
        var heading = titleBounds(Area.ALERTS).resolve(width, height);
        float buttonWidth = Math.min(.132f * height, heading.width() * .5f);
        return ControlBounds.relative((heading.x() + heading.width() - buttonWidth / 2) / width,
                (heading.y() + heading.height() / 2) / height, buttonWidth / height, .022f);
    }

    public ResolvedBounds resolve(Area area, float width, float height) {
        return bounds(area).resolve(width, height);
    }
}
