package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.sim.datacenter.config.definition.*;
import com.cpz.sim.datacenter.model.RackLocation;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AisleSelectionTest {
    private static final RackLocation A = new RackLocation("NORTH", "R01");
    private static final RackLocation B = new RackLocation("SOUTH", "R01");
    private static final RackLocation C = new RackLocation("WEST", "R02");
    private RoomMap room(List<HotAisleDefinition> aisles) {
        return new RoomMap(new DatacenterLayoutDefinition(null, aisles, List.of(
                new RackDefinition("R01", "NORTH", "01", List.of("S1")),
                new RackDefinition("R03", "NORTH", "03", List.of("S1")),
                new RackDefinition("R01", "SOUTH", "02", List.of("S1")),
                new RackDefinition("R02", "WEST", "02", List.of("S1")))));
    }
    @Test void selectionSynchronizesAndClearsUnrelatedRacks() {
        var room = room(List.of(new HotAisleDefinition("single", List.of("WEST")), new HotAisleDefinition("shared", List.of("SOUTH", "NORTH"))));
        var aisle = new AisleSelection(room);
        assertNull(aisle.selected()); assertTrue(aisle.canNext());
        assertEquals("--", aisle.columnName());
        aisle.selectRack(A); assertEquals("shared", aisle.selected().code()); assertEquals(A, room.selected());
        assertEquals("SOUTH–NORTH", aisle.columnName());
        assertFalse(aisle.canNext());
        aisle.selectRack(B); assertEquals(B, room.selected());
        aisle.change(-1); assertEquals("single", aisle.selected().code()); assertNull(room.selected());
        assertEquals("WEST", aisle.columnName());
        assertFalse(aisle.canPrevious());
        aisle.change(-1); assertEquals("WEST", aisle.columnName());
        aisle.selectRack(C); assertEquals(C, room.selected());
        aisle.change(1); assertNull(room.selected());
        aisle.selectRack(A); aisle.change(0); assertEquals(A, room.selected());
    }
    @Test void unassociatedAndAbsentAislesKeepRackSelection() {
        var room = room(List.of(new HotAisleDefinition("one", List.of("WEST"))));
        var aisle = new AisleSelection(room);
        aisle.selectRack(C); aisle.selectRack(A);
        assertNull(aisle.selected()); assertEquals(A, room.selected());
        var without = room(List.of()); var noAisles = new AisleSelection(without);
        noAisles.selectRack(B); assertNull(noAisles.selected()); assertFalse(noAisles.canNext()); assertEquals(B, without.selected());
    }
    @Test void geometryPreservesDeclaredColumnsAndGapsAfterResize() {
        var room = room(List.of(new HotAisleDefinition("shared", List.of("SOUTH", "NORTH"))));
        var aisle = new AisleSelection(room); aisle.change(1);
        for (int[] size : new int[][]{{1920, 1014}, {800, 800}}) {
            var layout = new RuntimeLayout(size[0], size[1]);
            var g = aisle.geometry(layout, size[0], size[1]);
            assertEquals(List.of("SOUTH", "NORTH"), new ArrayList<>(g.columns().keySet()));
            assertEquals(3, g.racks().size());
            var a = g.racks().get(A).resolve(size[0], size[1]);
            var b = g.racks().get(B).resolve(size[0], size[1]);
            assertTrue(b.x() < a.x()); assertTrue(a.y() < b.y());
            var container = layout.contentBounds(RuntimeLayout.Area.SELECTED_AISLE).resolve(size[0], size[1]);
            for (var bounds : g.racks().values()) {
                var r = bounds.resolve(size[0], size[1]);
                assertTrue(r.x()-r.width()/2 >= container.x() && r.x()+r.width()/2 <= container.x()+container.width());
                assertTrue(r.y()-r.height()/2 >= container.y() && r.y()+r.height()/2 <= container.y()+container.height());
            }
        }
    }
    @Test void metricsRetainOfflineMaximumAndClearMissingValues() {
        var location = new com.cpz.sim.datacenter.model.ServerLocation("NORTH", "R01", "S1");
        var offline = new com.cpz.sim.datacenter.snapshot.ServerGroupOperationalSnapshot("one", 1, 0, 0, 0, 0,
                Double.NaN, Double.NaN, 42, Optional.of(location));
        var metrics = AisleMetrics.from(offline, v -> v + "C");
        assertEquals("No online servers", metrics.status());
        assertEquals("--", metrics.average());
        assertEquals("--", metrics.load());
        assertEquals("42.0C", metrics.maximum());
        assertEquals("NORTH/R01/S1 *", metrics.locationText());
        assertEquals(Optional.of(location), metrics.maximumLocation());

        var missing = AisleMetrics.from(null, v -> "unexpected");
        assertEquals("No data", missing.status());
        assertEquals("--", missing.average());
        assertEquals("--", missing.maximum());
        assertEquals("--", missing.load());
        assertTrue(missing.maximumLocation().isEmpty());
    }

    @Test void perspectiveKeepsRoomRowsAndFindsVisibleFacesInDeclaredColumnOrder() {
        var columns = List.of("SOUTH", "NORTH", "WEST");
        var room = room(List.of(new HotAisleDefinition("group", columns)));
        var aisle = new AisleSelection(room);
        aisle.selectRack(A);
        for (int[] size : new int[][]{{1920, 993}, {800, 800}}) {
            var layout = new RuntimeLayout(size[0], size[1]);
            var bounds = layout.contentBounds(RuntimeLayout.Area.SELECTED_AISLE).resolve(size[0], size[1]);
            var geometry = aisle.perspective(layout, size[0], size[1]);
            assertEquals(columns, geometry.columns().stream().map(AislePerspective.Label::text).toList());
            assertEquals(List.of("01", "02", "03"), geometry.rows().stream().map(AislePerspective.RowLabel::text).toList());
            var floor = geometry.floor().center();
            assertNull(geometry.rackAt(floor.x(), floor.y()));
            for (var rack : geometry.racks()) {
                var top = rack.top().center();
                assertEquals(rack.location(), geometry.rackAt(top.x(), top.y()));
                for (var face : List.of(rack.top(), rack.side(), rack.front())) {
                    for (var p : List.of(face.a(), face.b(), face.c(), face.d())) {
                        assertTrue(p.x() >= bounds.x() && p.x() <= bounds.x() + bounds.width());
                        assertTrue(p.y() >= bounds.y() && p.y() <= bounds.y() + bounds.height());
                    }
                }
            }
            var sparse = AislePerspective.project(room, List.of("WEST"), bounds);
            assertEquals(List.of("01", "02", "03"), sparse.rows().stream().map(AislePerspective.RowLabel::text).toList());
            assertEquals(C, sparse.racks().getFirst().location());
            var missing = sparse.racks().getFirst().top().center();
            assertNull(sparse.rackAt(missing.x(), sparse.rows().getLast().textAnchor().y()));
        }
    }

    @Test void perspectiveAlignsLabelsAndHitsWithEightTwelveAndTwentyRows() {
        var columns = List.of("NORTH", "SOUTH");
        var layout = new RuntimeLayout(1920, 993);
        var bounds = layout.contentBounds(RuntimeLayout.Area.SELECTED_AISLE).resolve(1920, 993);
        for (int count : new int[]{8, 12, 20}) {
            var racks = new ArrayList<RackDefinition>();
            for (int row = 1; row <= count; row++) {
                String code = String.format(Locale.ROOT, "R%02d", row);
                for (String column : columns) racks.add(new RackDefinition(code, column, code, List.of("S1")));
            }
            var full = new RoomMap(new DatacenterLayoutDefinition(null, List.of(), racks));
            var complete = AislePerspective.project(full, columns, bounds);
            int hole = count / 2;
            var missing = new RackLocation("NORTH", complete.rows().get(hole).text());
            var gap = complete.racks().stream().filter(r -> r.location().equals(missing))
                    .findFirst().orElseThrow().top().center();
            racks.removeIf(rack -> rack.column().equals(missing.column())
                    && (rack.code().equals(missing.rackCode().value()) || rack.row().equals(complete.rows().getLast().text())));
            var sparse = new RoomMap(new DatacenterLayoutDefinition(null, List.of(), racks));
            for (var group : List.of(columns, List.of("NORTH"), List.of("SOUTH"))) {
                var geometry = AislePerspective.project(sparse, group, bounds);
                assertEquals(complete.rows().stream().map(AislePerspective.RowLabel::text).toList(),
                        geometry.rows().stream().map(AislePerspective.RowLabel::text).toList());
                float step = geometry.rows().getFirst().height();
                float margin = Math.abs(geometry.rows().getFirst().rackEdge().x() - geometry.rows().getFirst().textAnchor().x());
                for (var label : geometry.rows()) {
                    var anchor = label.textAnchor();
                    assertEquals(label.rackEdge().y(), anchor.y(), .001f);
                    assertEquals(margin, Math.abs(label.rackEdge().x() - anchor.x()), .001f);
                    assertTrue(anchor.x() - label.width() >= bounds.x());
                    assertTrue(anchor.x() + label.width() <= bounds.x() + bounds.width());
                    assertTrue(anchor.y() - step / 2 >= bounds.y());
                    assertTrue(anchor.y() + step / 2 <= bounds.y() + bounds.height());
                    for (var rack : geometry.racks()) {
                        if (!rack.model().row().equals(label.text())) continue;
                        var center = rack.top().center();
                        assertEquals(anchor.y(), center.y(), .001f);
                        assertEquals(rack.location(), geometry.rackAt(center.x(), center.y()));
                        assertEquals(step, rack.top().d().y() - rack.top().a().y(), .001f);
                        if (rack.location().column().equals(group.getFirst())) {
                            assertEquals(label.rackEdge().x(), rack.top().a().interpolate(rack.top().d(), .5f).x(), .001f);
                        }
                    }
                }
                for (int i = 1; i < count; i++) {
                    assertEquals(step, geometry.rows().get(i).textAnchor().y() - geometry.rows().get(i - 1).textAnchor().y(), .001f);
                }
                for (var label : geometry.columns()) {
                    var bank = geometry.racks().stream().filter(r -> r.location().column().equals(label.text())).toList();
                    var back = bank.getFirst();
                    assertEquals(back.top().a().interpolate(back.side().b(), .5f).x(), label.center().x(), .001f);
                    assertTrue(label.center().y() + label.height() / 2 < back.top().a().y());
                    var nearest = bank.getLast();
                    var face = nearest.front();
                    assertSame(nearest.top().d(), face.a());
                    assertSame(nearest.top().c(), face.b());
                    assertSame(nearest.side().c(), face.c());
                    assertEquals(face.c().y(), face.d().y(), .001f);
                    assertTrue(Math.abs(face.d().x() - face.a().x()) > 0);
                    assertTrue(Math.abs(face.c().x() - face.d().x()) < Math.abs(face.c().x() - face.a().x()));
                    var inside = face.center();
                    assertEquals(nearest.location(), geometry.rackAt(inside.x(), inside.y()));
                    float outsideX = face.a().x() + (face.d().x() - face.a().x()) * .25f;
                    float outsideY = face.a().y() + (face.d().y() - face.a().y()) * .75f;
                    assertNull(geometry.rackAt(outsideX, outsideY));
                    var previous = bank.get(bank.size() - 2).front();
                    assertEquals(previous.a().x(), previous.d().x(), .001f);
                }
                var floor = geometry.floor().center();
                assertNull(geometry.rackAt(floor.x(), floor.y()));
            }
            var geometry = AislePerspective.project(sparse, columns, bounds);
            assertNull(geometry.rackAt(gap.x(), gap.y()));
        }
    }
}
