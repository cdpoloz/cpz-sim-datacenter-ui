package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.geometry.ResolvedBounds;
import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.sim.datacenter.ui.runtime.SelectedAisleConfig.ArrowDirection;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

/** Projected rack surfaces in back-to-front drawing order and the surrounding artwork. */
record AislePerspective(List<Rack> racks, List<Label> columns, List<RowLabel> rows, Quad floor,
                        UnavailableBank unavailableBank, List<Arrow> sideArrows, List<Arrow> floorArrows) {
    static final AislePerspective EMPTY = new AislePerspective(List.of(), List.of(), List.of(), null, null,
            List.of(), List.of());
    // Proportions of the rack banks in the CLASSIC aisle artwork.
    private static final float AISLE_WIDTH = .22f;
    private static final float FAR_SCALE = .76f;
    private static final float BANK_SPAN = .78f;
    private static final float ROW_SPAN = .815f;

    record Point(float x, float y) {
        Point interpolate(Point other, float fraction) {
            return new Point(x + (other.x - x) * fraction, y + (other.y - y) * fraction);
        }
    }

    record Quad(Point a, Point b, Point c, Point d) {
        Point center() {
            return a.interpolate(b, .5f).interpolate(d.interpolate(c, .5f), .5f);
        }

        boolean contains(float x, float y) {
            // Both windings occur because the right bank mirrors the left.
            float ab = cross(a, b, x, y), bc = cross(b, c, x, y);
            float cd = cross(c, d, x, y), da = cross(d, a, x, y);
            return (ab >= 0 && bc >= 0 && cd >= 0 && da >= 0)
                    || (ab <= 0 && bc <= 0 && cd <= 0 && da <= 0);
        }

        private static float cross(Point a, Point b, float x, float y) {
            return (b.x - a.x) * (y - a.y) - (b.y - a.y) * (x - a.x);
        }
    }

    record Rack(RoomMap.Rack model, Quad top, Quad side, Quad front, boolean bankEnd) {
        RackLocation location() { return model.location(); }
    }

    record Label(String text, Point center, float width, float height) { }

    record RowLabel(String text, Point rackEdge, Point textAnchor, float width, float height, float depth) { }

    record UnavailableBank(List<Quad> topBands, Quad side, Quad front) { }

    record Arrow(Point tail, Point tip, float headWidth) { }

    private record Bank(float outer, float inner) {
        float fold() { return inner + (outer - inner) * .16f; }
    }

    RackLocation rackAt(float x, float y) {
        for (var rack : racks.reversed()) {
            if (rack.front.contains(x, y) || rack.side.contains(x, y) || rack.top.contains(x, y)) {
                return rack.location();
            }
        }
        return null;
    }

    static AislePerspective project(RoomMap room, List<String> columnCodes, ResolvedBounds bounds) {
        return project(room, columnCodes, bounds, ArrowDirection.TOP);
    }

    static AislePerspective project(RoomMap room, List<String> columnCodes, ResolvedBounds bounds,
                                    ArrowDirection direction) {
        if (columnCodes.isEmpty() || bounds.width() <= 0 || bounds.height() <= 0) return EMPTY;
        // Use the room's row positions even when neither side has a rack at a given position.
        var rowCodes = room.racks().stream().map(RoomMap.Rack::row).distinct().sorted().toList();
        int columnCount = columnCodes.size();
        // A wall aisle uses the same proportions as a pair, with the bank on its inward-facing side.
        int lanes = Math.max(2, columnCount);
        int leftLanes = (lanes + 1) / 2;
        int firstLane = columnCount == 1 && room.columns().indexOf(columnCodes.getFirst()) < room.columns().size() / 2f
                ? 1 : 0;
        float laneWidth = (1 - AISLE_WIDTH) / lanes;
        float aisleLeft = -.5f + leftLanes * laneWidth;
        float aisleRight = aisleLeft + AISLE_WIDTH;
        int rowCount = rowCodes.size();
        float rowHeight = bounds.height() * ROW_SPAN / rowCount;
        float rackHeight = Math.min(.027f, ROW_SPAN * .44f / rowCount);
        var rows = new ArrayList<RowLabel>();
        var columns = new ArrayList<Label>();
        var racks = new ArrayList<Rack>();
        var banks = new ArrayList<Bank>();
        var sideArrows = new ArrayList<Arrow>();
        var floor = new Quad(point(bounds, aisleLeft, 0, rackHeight), point(bounds, aisleRight, 0, rackHeight),
                point(bounds, aisleRight, 1, rackHeight), point(bounds, aisleLeft, 1, rackHeight));

        for (int i = 0; i < columnCount; i++) {
            var bank = bankAt(firstLane + i, leftLanes, laneWidth);
            banks.add(bank);
            var anchor = point(bounds, (bank.outer + bank.inner) / 2, 0, -.049f);
            float width = Math.abs(bank.outer - bank.inner) * bounds.width() * BANK_SPAN * FAR_SCALE;
            columns.add(new Label(columnCodes.get(i), anchor, width, bounds.height() * .045f));
        }
        float gutter = Math.min(bounds.width() * .060f, bounds.height() * .065f);
        for (int row = 0; row < rowCount; row++) {
            float depth = (row + .5f) / rowCount;
            var edge = point(bounds, banks.getFirst().outer, depth, 0);
            // Label a single right bank from its outside edge so the text stays off the aisle floor.
            float anchorX = edge.x + (firstLane == 0 ? -gutter : gutter);
            float available = firstLane == 0 ? anchorX - bounds.x() : bounds.x() + bounds.width() - anchorX;
            rows.add(new RowLabel(rowCodes.get(row), edge, new Point(anchorX, edge.y),
                    Math.min(bounds.width() * .15f, available), rowHeight, depth));
        }

        // RoomMap sorts each column from far to near. A bank can end before the last room row.
        var nearestRows = new LinkedHashMap<String, String>();
        for (var rack : room.racks()) {
            if (columnCodes.contains(rack.location().column())) {
                nearestRows.put(rack.location().column(), rack.row());
            }
        }
        var visibleColumns = columnCodes.stream().filter(nearestRows::containsKey).toList();
        for (var model : room.racks()) {
            int column = columnCodes.indexOf(model.location().column());
            if (column < 0) continue;
            var bank = banks.get(column);
            int row = rowCodes.indexOf(model.row());
            float back = row / (float) rowCount;
            float front = (row + 1f) / rowCount;
            var backOuter = point(bounds, bank.outer, back, 0);
            var frontOuter = point(bounds, bank.outer, front, 0);
            var backFold = point(bounds, bank.fold(), back, 0);
            var frontFold = point(bounds, bank.fold(), front, 0);
            var backInner = point(bounds, bank.inner, back, rackHeight);
            var frontInner = point(bounds, bank.inner, front, rackHeight);
            var frontBase = point(bounds, bank.outer, front, rackHeight);
            String code = model.location().column();
            boolean bankEnd = model.row().equals(nearestRows.get(code));
            if (bankEnd && (code.equals(visibleColumns.getFirst()) || code.equals(visibleColumns.getLast()))) {
                // Inset the lower outer corner along the front base. The other three vertices
                // stay shared with the top and the aisle-facing side.
                frontBase = insetFrontBase(frontOuter, frontBase, frontInner);
            }
            racks.add(new Rack(model, new Quad(backOuter, backFold, frontFold, frontOuter),
                    new Quad(backFold, backInner, frontInner, frontFold),
                    new Quad(frontOuter, frontFold, frontInner, frontBase), bankEnd));
            // Only the two outside gutters are clear when an aisle contains extra banks.
            if (column == 0 || column == columnCount - 1) {
                var edge = backOuter.interpolate(frontOuter, .5f);
                float outward = Math.signum(bank.outer - bank.inner);
                float depth = (back + front) * .5f;
                float length = gutter * .70f * (FAR_SCALE + (1 - FAR_SCALE) * depth);
                var tip = new Point(edge.x + outward * gutter * .13f, edge.y);
                var tail = new Point(tip.x + outward * length, edge.y);
                sideArrows.add(new Arrow(tail, tip, Math.min(rowHeight * .48f, length * .45f)));
            }
        }
        racks.sort(Comparator.comparing(rack -> rack.top.a.y));
        var unavailableBank = columnCount == 1
                ? projectUnavailableBank(bounds, bankAt(1 - firstLane, leftLanes, laneWidth), rowCount, rackHeight)
                : null;
        return new AislePerspective(List.copyOf(racks), List.copyOf(columns), List.copyOf(rows), floor,
                unavailableBank, List.copyOf(sideArrows), projectFloorArrows(floor, direction));
    }

    private static List<Arrow> projectFloorArrows(Quad floor, ArrowDirection direction) {
        int count = 4;
        var arrows = new ArrayList<Arrow>(count);
        var far = floor.a.interpolate(floor.b, .5f);
        var near = floor.d.interpolate(floor.c, .5f);
        float slotHeight = (near.y - far.y) / count;
        for (int i = 0; i < count; i++) {
            float depth = (i + .5f) / count;
            float floorWidth = floor.b.interpolate(floor.c, depth).x - floor.a.interpolate(floor.d, depth).x;
            float length = Math.min(floorWidth * .38f, slotHeight * .46f);
            float halfDepth = length / (2 * (near.y - far.y));
            var upper = far.interpolate(near, depth - halfDepth);
            var lower = far.interpolate(near, depth + halfDepth);
            // Depth runs from the upper end (0) to the lower end (1) of the aisle.
            boolean pointsDown = direction == ArrowDirection.BOTTOM || (direction == ArrowDirection.BOTH && depth > .5f);
            arrows.add(pointsDown ? new Arrow(upper, lower, length * .66f) : new Arrow(lower, upper, length * .66f));
        }
        return List.copyOf(arrows);
    }

    private static Bank bankAt(int lane, int leftLanes, float laneWidth) {
        boolean onLeft = lane < leftLanes;
        float start = -.5f + lane * laneWidth + (onLeft ? 0 : AISLE_WIDTH);
        return new Bank(start + (onLeft ? .08f : .92f) * laneWidth,
                start + (onLeft ? .97f : .03f) * laneWidth);
    }

    private static UnavailableBank projectUnavailableBank(ResolvedBounds bounds, Bank bank, int rowCount, float rackHeight) {
        var topBands = new ArrayList<Quad>(rowCount);
        var outer = point(bounds, bank.outer, 0, 0);
        var fold = point(bounds, bank.fold(), 0, 0);
        var backFold = fold;
        for (int row = 1; row <= rowCount; row++) {
            float depth = row / (float) rowCount;
            var nextOuter = point(bounds, bank.outer, depth, 0);
            var nextFold = point(bounds, bank.fold(), depth, 0);
            topBands.add(new Quad(outer, fold, nextFold, nextOuter));
            outer = nextOuter;
            fold = nextFold;
        }
        var backInner = point(bounds, bank.inner, 0, rackHeight);
        var frontInner = point(bounds, bank.inner, 1, rackHeight);
        var frontBase = point(bounds, bank.outer, 1, rackHeight);
        return new UnavailableBank(List.copyOf(topBands),
                new Quad(backFold, backInner, frontInner, fold),
                new Quad(outer, fold, frontInner, insetFrontBase(outer, frontBase, frontInner)));
    }

    private static Point insetFrontBase(Point outer, Point base, Point inner) {
        float fraction = Math.min(.25f, (base.y - outer.y) / Math.abs(inner.x - base.x));
        return base.interpolate(inner, fraction);
    }

    private static Point point(ResolvedBounds bounds, float across, float depth, float heightOffset) {
        float scale = FAR_SCALE + (1 - FAR_SCALE) * depth;
        return new Point(bounds.x() + bounds.width() * (.50f + across * scale * BANK_SPAN),
                bounds.y() + bounds.height() * (.060f + depth * ROW_SPAN + heightOffset * scale));
    }
}
