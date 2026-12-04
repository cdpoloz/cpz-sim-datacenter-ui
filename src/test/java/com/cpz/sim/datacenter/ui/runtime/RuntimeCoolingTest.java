package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.sim.datacenter.config.json.JsonDatacenterConfigLoader;
import com.cpz.processing.controls.controls.button.Button;
import com.cpz.processing.controls.controls.toggle.Toggle;
import com.cpz.processing.controls.core.input.PointerEvent;
import com.cpz.processing.controls.core.overlay.OverlayManager;
import com.cpz.processing.controls.core.overlay.tooltip.TooltipBounds;
import com.cpz.processing.controls.core.overlay.tooltip.util.TooltipOverlayController;
import com.cpz.sim.datacenter.cooling.CoolingUnitType;
import com.cpz.sim.datacenter.model.RackLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import processing.core.PApplet;
import processing.event.MouseEvent;
import static org.junit.jupiter.api.Assertions.*;

class RuntimeCoolingTest {
    @TempDir Path tmp;
    private RuntimeSession fixture(boolean coupled, boolean noExhaust) throws Exception {
        return fixture(coupled, 4, noExhaust ? 0 : 5, false);
    }

    private RuntimeSession fixture(boolean coupled, int supplyCount, int exhaustCount, boolean unmappedSupply) throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var root = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(Path.of("data/config/datacenter.json").toFile());
        var cooling = (com.fasterxml.jackson.databind.node.ObjectNode) root.get("cooling");
        var supplies = cooling.withArray("supplyUnits");
        ((com.fasterxml.jackson.databind.node.ObjectNode)supplies.get(0)).put("code", "NORTH-FAN-A").put("initiallyEnabled", true);
        ((com.fasterxml.jackson.databind.node.ObjectNode)supplies.get(1)).put("code", "OTHER-FAN").put("initiallyEnabled", false);
        if (unmappedSupply) {
            // The two peak zones are separated vertically, so this unit has no unambiguous map position.
            var influences = ((com.fasterxml.jackson.databind.node.ObjectNode) supplies.get(1)).putArray("influences");
            influences.addObject().put("zoneCode", "ZONE-C03-CENTER").put("weight", .5);
            influences.addObject().put("zoneCode", "ZONE-C04-BOTTOM").put("weight", .5);
        }
        while (supplies.size() > supplyCount) supplies.remove(supplies.size() - 1);
        var exhausts = cooling.withArray("exhaustUnits");
        while (exhausts.size() > exhaustCount) exhausts.remove(exhausts.size() - 1);
        if (!coupled) { root.remove("roomAirTemperature"); root.remove("rackCooling"); }
        var path = tmp.resolve("config-" + coupled + "-" + supplyCount + "-" + exhaustCount + ".json"); mapper.writeValue(path.toFile(), root);
        var props = new Properties(); try(var in=Files.newInputStream(Path.of("data/config.properties"))) { props.load(in); }
        return new RuntimeSession(new JsonDatacenterConfigLoader().load(path),props);
    }
    @Test void individualAndMasterOperateRealUnitsWithoutAdvancingPausedSnapshot() throws Exception {
        for (boolean coupled : new boolean[]{true,false}) {
            var session = fixture(coupled,false); var before = session.snapshot();
            assertTrue(session.coolingEnabled("NORTH-FAN-A")); assertFalse(session.coolingEnabled("OTHER-FAN"));
            assertEquals(1, session.coolingActive(CoolingUnitType.SUPPLY));
            session.setCoolingEnabled("OTHER-FAN",true);
            assertEquals(2, session.coolingActive(CoolingUnitType.SUPPLY));
            session.setCoolingGroup(CoolingUnitType.EXHAUST,true);
            assertEquals(2, session.coolingActive(CoolingUnitType.SUPPLY));
            session.setCoolingGroup(CoolingUnitType.SUPPLY,false);
            assertEquals(0, session.coolingActive(CoolingUnitType.SUPPLY));
            assertEquals(5, session.coolingActive(CoolingUnitType.EXHAUST));
            assertSame(before, session.snapshot());
            session.step(); assertEquals(before.tickIndex()+1,session.snapshot().tickIndex());
            assertFalse(session.snapshot().coolingSnapshot().orElseThrow().findUnit("NORTH-FAN-A").orElseThrow().enabled());
        }
    }
    @Test void rackCoolingTargetsFullLocationAndDoesNotRewriteLastTick() throws Exception {
        var session=fixture(true,false); var first = new RackLocation("C01","R01"); var other=new RackLocation("C02","R01");
        assertTrue(session.rackCoolingAvailable()); var unit=session.rackCooling(first).orElseThrow();
        assertTrue(session.rackCooling(other).isEmpty());
        var snapshot=session.snapshot(); var last=unit.lastTick();
        session.setRackCooling(first,!unit.enabled());
        assertNotEquals(unit.enabled(),session.rackCooling(first).orElseThrow().enabled());
        assertEquals(last,session.rackCooling(first).orElseThrow().lastTick()); assertSame(snapshot,session.snapshot());
        session.setRackCooling(other,true); session.setRackCooling(null,true);
        assertNotEquals(unit.enabled(),session.rackCooling(first).orElseThrow().enabled());
        session.step(); assertEquals(snapshot.tickIndex()+1,session.snapshot().tickIndex());
        assertEquals(!unit.enabled(),session.rackCooling(first).orElseThrow().lastTick().orElseThrow().equipment().enabled());
        var legacy=fixture(false,false); assertFalse(legacy.rackCoolingAvailable()); assertTrue(legacy.rackCooling(first).isEmpty());
    }
    @Test void noUnitsOfOneTypeDoesNotImplyActiveMaster() throws Exception {
        var session=fixture(true,true);
        assertEquals(0,session.coolingUnits().stream().filter(u -> u.type()==CoolingUnitType.EXHAUST).count());
        assertEquals(0,session.coolingActive(CoolingUnitType.EXHAUST));
        session.setCoolingGroup(CoolingUnitType.EXHAUST,true); assertEquals(0,session.coolingActive(CoolingUnitType.EXHAUST));
        var sketch=new processing.core.PApplet(); sketch.width=1920; sketch.height=1011;
        var panel=new CoolingRoomPanel(sketch,null,session,new RuntimeLayout(1920,1011));
        var masters=(List<?>)field(panel,"masters");
        assertFalse(((com.cpz.processing.controls.controls.button.Button)masters.getLast()).isEnabled());
    }
    @Test void roomCoolingControlsRespectVisibilityWithResize() throws Exception {
        var session=fixture(true,false);
        var sketch=new RuntimeTestApplet(1920, 1011);
        var layout=new RuntimeLayout(sketch.width,sketch.height);
        var panel=new CoolingRoomPanel(sketch,null,session,layout);
        panel.setUnmappedFanCount(1);
        var tab=(com.cpz.processing.controls.controls.button.Button) field(panel,"tab");
        var units=(List<?>)field(panel,"unitButtons");
        var first=(com.cpz.processing.controls.controls.button.Button)units.getFirst();
        var before=session.snapshot();
        click(panel, first.getTooltipBounds()); assertTrue(session.coolingEnabled("NORTH-FAN-A"));
        click(panel,tab.getTooltipBounds()); assertTrue(panel.showing());
        click(panel,first.getTooltipBounds()); assertFalse(session.coolingEnabled("NORTH-FAN-A"));
        var masters=(List<?>)field(panel,"masters");
        click(panel,((com.cpz.processing.controls.controls.button.Button)masters.getFirst()).getTooltipBounds());
        assertEquals(4,session.coolingActive(CoolingUnitType.SUPPLY));
        var navigation=(List<?>)field(panel,"navigation");
        click(panel,((com.cpz.processing.controls.controls.button.Button)navigation.getLast()).getTooltipBounds());
        assertEquals(1, units.stream().filter(item -> ((com.cpz.processing.controls.controls.button.Button)item).isVisible()).count());
        assertFalse(first.isVisible());
        click(panel,((com.cpz.processing.controls.controls.button.Button)navigation.getFirst()).getTooltipBounds());
        assertTrue(first.isVisible());
        sketch.width=800;sketch.height=800;panel.resize(new RuntimeLayout(800,800),800,800);
        click(panel,tab.getTooltipBounds()); assertFalse(panel.showing());
        click(panel,first.getTooltipBounds()); assertEquals(4,session.coolingActive(CoolingUnitType.SUPPLY));
        assertSame(before,session.snapshot());
    }

    @Test void snowflakeUpdatesOnlyTheSelectedUnitAndItsTooltipWhilePaused() throws Exception {
        var session = fixture(true, false);
        var room = new RoomMap(session.definition().layout());
        var sketch = new RuntimeTestApplet(1920, 1011);
        var layout = new RuntimeLayout(sketch.width, sketch.height);
        var props = new Properties();
        try (var in = Files.newInputStream(Path.of("data/config.properties"))) { props.load(in); }
        var first = new RackLocation("C01", "R01");
        var second = new RackLocation("C01", "R06");
        var unequipped = new RackLocation("C01", "R02");
        var snapshot = session.snapshot();
        try (var view = new RuntimeView(sketch, layout, null, room, session, new RuntimeClock(props, () -> 0))) {
            var rack = (RackCoolingPanel) field(view, "rackCoolingPanel");
            var snowflake = (Toggle) field(rack, "snowflake");
            var overlays = (OverlayManager) field(view, "overlays");
            var bounds = snowflake.getTooltipBounds();
            var tooltip = snowflake.getTooltip();
            var originalLines = tooltip.getText().lines().toList();
            assertEquals(6, originalLines.size());
            assertEquals("INTERNAL RACK COOLING: ON", originalLines.getFirst());
            assertEquals("ELECTRICAL INPUT: 1.00 kW", originalLines.getLast());
            assertEquals(1, snowflake.getState());

            mouse(view, MouseEvent.MOVE, bounds.centerX(), bounds.centerY());
            assertEquals(1, overlays.getActiveOverlays().size());
            mouse(view, MouseEvent.PRESS, bounds.centerX(), bounds.centerY());
            assertTrue(session.rackCooling(first).orElseThrow().enabled());
            mouse(view, MouseEvent.RELEASE, bounds.centerX(), bounds.centerY());
            assertEquals(0, snowflake.getState());
            assertFalse(session.rackCooling(first).orElseThrow().enabled());
            assertTrue(session.rackCooling(second).orElseThrow().enabled());
            var offLines = tooltip.getText().lines().toList();
            assertEquals("INTERNAL RACK COOLING: OFF", offLines.getFirst());
            assertEquals("ELECTRICAL INPUT: 0.00 kW", offLines.getLast());
            assertEquals(originalLines.subList(1, 5), offLines.subList(1, 5));
            assertEquals(1, overlays.getActiveOverlays().size());

            mouse(view, MouseEvent.EXIT, bounds.centerX(), bounds.centerY());
            assertTrue(overlays.getActiveOverlays().isEmpty());
            mouse(view, MouseEvent.MOVE, bounds.centerX(), bounds.centerY());
            mouse(view, MouseEvent.PRESS, bounds.centerX(), bounds.centerY());
            room.select(second);
            rack.refresh();
            assertTrue(overlays.getActiveOverlays().isEmpty());
            mouse(view, MouseEvent.RELEASE, bounds.centerX(), bounds.centerY());
            assertTrue(session.rackCooling(second).orElseThrow().enabled());
            var selected = session.rackCooling(second).orElseThrow();
            assertTrue(tooltip.getText().contains(String.format(Locale.ROOT, "RACK AIR TEMP: %.1f°C",
                    selected.lastTick().orElseThrow().airTemperatureCelsius())));

            room.select(unequipped);
            rack.refresh();
            assertFalse(snowflake.isVisible());
            assertFalse(snowflake.isEnabled());
            assertFalse(tooltip.isEnabled());
            assertEquals("", tooltip.getText());
            mouse(view, MouseEvent.MOVE, bounds.centerX(), bounds.centerY());
            mouse(view, MouseEvent.PRESS, bounds.centerX(), bounds.centerY());
            mouse(view, MouseEvent.RELEASE, bounds.centerX(), bounds.centerY());
            assertTrue(overlays.getActiveOverlays().isEmpty());
            assertFalse(session.rackCooling(first).orElseThrow().enabled());
            assertTrue(session.rackCooling(second).orElseThrow().enabled());

            room.select(first);
            rack.refresh();
            assertEquals(0, snowflake.getState());
            mouse(view, MouseEvent.PRESS, bounds.centerX(), bounds.centerY());
            mouse(view, MouseEvent.RELEASE, bounds.centerX(), bounds.centerY());
            assertEquals(1, snowflake.getState());
            assertTrue(session.rackCooling(first).orElseThrow().enabled());
            assertEquals(originalLines, tooltip.getText().lines().toList());
            mouse(view, MouseEvent.MOVE, 1, 1);
            assertTrue(overlays.getActiveOverlays().isEmpty());
            assertSame(snapshot, session.snapshot());
        }
    }

    @Test void coolingButtonsRemainInsideTheirAreasAtDifferentSizes() throws Exception {
        var session=fixture(true,false); var room=RoomMap.load();
        var sketch=new RuntimeTestApplet(1920, 1011);
        var panel=new CoolingRoomPanel(sketch,null,session,new RuntimeLayout(1920,1011));
        var rack = new RackCoolingPanel(sketch, session, room,
                new TooltipOverlayController(sketch, new OverlayManager()));
        for (int[] size : new int[][]{{1920,1011},{800,800}}) {
            sketch.width=size[0]; sketch.height=size[1]; var layout=new RuntimeLayout(size[0],size[1]);
            panel.resize(layout,size[0],size[1]); rack.resize();
            var roomBounds=layout.contentBounds(RuntimeLayout.Area.ROOM).resolve(size[0],size[1]);
            for(String name:List.of("masters","unitButtons","navigation")) for(Object item:(List<?>)field(panel,name)) {
                var b=((com.cpz.processing.controls.controls.button.Button)item).getTooltipBounds();
                assertTrue(b.x() >= roomBounds.x()-.01 && b.y() >= roomBounds.y()-.01 && b.x()+b.width() <= roomBounds.x()+roomBounds.width()+.01 && b.y()+b.height() <= roomBounds.y()+roomBounds.height()+.01);
            }
            var frame = layout.resolve(RuntimeLayout.Area.SELECTED_RACK, size[0], size[1]);
            var icon = ((com.cpz.processing.controls.controls.toggle.Toggle) field(rack, "snowflake")).getTooltipBounds();
            assertTrue(icon.x() >= frame.x() && icon.y() >= frame.y()
                    && icon.x() + icon.width() <= frame.x() + frame.width()
                    && icon.y() + icon.height() <= frame.y() + frame.height());
            assertEquals(session.rackCoolingTooltipTextSize() * sketch.height,
                    ((Toggle) field(rack, "snowflake")).getTooltip().getStyleConfig().textSize, .001f);
        }
    }
    @Test void mapMastersControlBothGroupsAndCoolingAccessFollowsPlacement() throws Exception {
        var session = fixture(true, false);
        var room = new RoomMap(session.definition().layout());
        var sketch = new RuntimeTestApplet(1480, 820);
        var props = new Properties();
        try (var in = Files.newInputStream(Path.of("data/config.properties"))) { props.load(in); }
        try (var view = new RuntimeView(sketch, new RuntimeLayout(sketch.width, sketch.height), null, room,
                session, new RuntimeClock(props, () -> 0))) {
            var map = (RoomMapPanel) field(view, "mapPanel");
            var cooling = (CoolingRoomPanel) field(view, "coolingPanel");
            var tab = (Button) field(cooling, "tab");
            var masters = (List<?>) field(map, "masters");
            var supply = (Button) masters.getFirst();
            var exhaust = (Button) masters.getLast();
            assertEquals(0, map.unmappedFanCount());
            assertFalse(tab.isVisible());
            click(view, tab);
            assertFalse(cooling.showing());
            assertEquals(new RackLocation("C01", "R01"), room.selected());

            var chosen = new RackLocation("C08", "R07");
            var rack = room.geometry(new RuntimeLayout(sketch.width, sketch.height), sketch.width, sketch.height)
                    .racks().stream().filter(p -> p.rack().location().equals(chosen)).findFirst().orElseThrow()
                    .bounds().resolve(sketch.width, sketch.height);
            mouse(view, MouseEvent.PRESS, rack.x(), rack.y());
            mouse(view, MouseEvent.RELEASE, rack.x(), rack.y());
            assertEquals(chosen, room.selected());

            resize(view, sketch, 680, 500);
            assertEquals(9, map.unmappedFanCount());
            assertEquals("Cooling +9", tab.getText());
            assertTrue(tab.isVisible());
            assertTrue(supply.getTooltipBounds().x() + supply.getTooltipBounds().width() < exhaust.getTooltipBounds().x());
            assertTrue(supply.getTooltipBounds().y() + supply.getTooltipBounds().height() < tab.getTooltipBounds().y());
            assertTrue(exhaust.getTooltipBounds().y() + exhaust.getTooltipBounds().height() < tab.getTooltipBounds().y());

            // Supply starts mixed. Both groups must include every fan missing from the map.
            assertTrue(session.coolingGroupEnabled(CoolingUnitType.SUPPLY));
            click(view, supply);
            assertEquals(0, session.coolingActive(CoolingUnitType.SUPPLY));
            click(view, supply);
            assertEquals(4, session.coolingActive(CoolingUnitType.SUPPLY));
            click(view, exhaust);
            assertEquals(5, session.coolingActive(CoolingUnitType.EXHAUST));
            click(view, tab);
            assertEquals("Map", tab.getText());
            var units = (List<?>) field(cooling, "unitButtons");
            var firstExhaust = (Button) units.get(4);
            assertTrue(firstExhaust.isVisible());
            assertTrue(firstExhaust.getText().endsWith(" ON"));
            click(view, firstExhaust);
            assertEquals(4, session.coolingActive(CoolingUnitType.EXHAUST));
            assertTrue(session.coolingGroupEnabled(CoolingUnitType.EXHAUST));
            click(view, tab);
            click(view, exhaust);
            assertEquals(0, session.coolingActive(CoolingUnitType.EXHAUST));
            click(view, exhaust);
            assertEquals(5, session.coolingActive(CoolingUnitType.EXHAUST));
            assertEquals(4, session.coolingActive(CoolingUnitType.SUPPLY));

            click(view, tab);
            resize(view, sketch, 1120, 520);
            assertTrue(cooling.showing());
            assertEquals(5, map.unmappedFanCount());
            click(view, tab);
            assertEquals("Cooling +5", tab.getText());
            click(view, tab);
            resize(view, sketch, 1480, 820);
            assertFalse(cooling.showing());
            assertFalse(tab.isVisible());
            assertEquals(0, map.unmappedFanCount());
            assertEquals(chosen, room.selected());
        }
    }

    @Test void mapMasterThresholdIsPerGroupAndIncludesOneFanOnlyInCooling() throws Exception {
        var props = new Properties();
        try (var in = Files.newInputStream(Path.of("data/config.properties"))) { props.load(in); }
        for (int[] counts : new int[][]{{0, 2}, {4, 0}, {1, 5}, {2, 1}}) {
            boolean oneSupplyOffMap = counts[0] == 2;
            var session = fixture(true, counts[0], counts[1], oneSupplyOffMap);
            var sketch = new RuntimeTestApplet(1480, 820);
            var room = new RoomMap(session.definition().layout());
            try (var view = new RuntimeView(sketch, new RuntimeLayout(sketch.width, sketch.height), null, room,
                    session, new RuntimeClock(props, () -> 0))) {
                var map = (RoomMapPanel) field(view, "mapPanel");
                var masters = (List<?>) field(map, "masters");
                var types = List.of(CoolingUnitType.SUPPLY, CoolingUnitType.EXHAUST);
                for (int[] size : new int[][]{{1480, 820}, {680, 500}, {1480, 820}}) {
                    resize(view, sketch, size[0], size[1]);
                    for (int i = 0; i < types.size(); i++) {
                        var type = types.get(i);
                        var otherType = types.get(1 - i);
                        var master = (Button) masters.get(i);
                        boolean visible = counts[i] >= 2;
                        assertEquals(visible, master.isVisible(), type.toString());
                        var bounds = master.getTooltipBounds();
                        var center = new PointerEvent(PointerEvent.Type.PRESS, bounds.centerX(), bounds.centerY());
                        assertEquals(visible, master.canConsumePointerEvent(center), type.toString());
                        long active = session.coolingActive(type);
                        long otherActive = session.coolingActive(otherType);
                        click(view, master);
                        assertEquals(visible ? (active > 0 ? 0 : counts[i]) : active, session.coolingActive(type));
                        assertEquals(otherActive, session.coolingActive(otherType));
                        assertEquals(visible, master.isVisible());
                    }
                }
                if (oneSupplyOffMap) {
                    var fans = (Map<?, ?>) field(map, "fans");
                    assertTrue(fans.containsKey("NORTH-FAN-A"));
                    assertFalse(fans.containsKey("OTHER-FAN"));
                    assertEquals(1, map.unmappedFanCount());
                    var supply = (Button) masters.getFirst();
                    var cooling = (CoolingRoomPanel) field(view, "coolingPanel");
                    var tab = (Button) field(cooling, "tab");
                    assertEquals("Cooling +1", tab.getText());
                    assertTrue(tab.isVisible());
                    session.setCoolingGroup(CoolingUnitType.SUPPLY, false);
                    click(view, supply);
                    assertTrue(session.coolingEnabled("NORTH-FAN-A"));
                    assertTrue(session.coolingEnabled("OTHER-FAN"));
                    click(view, tab);
                    var units = (List<?>) field(cooling, "unitButtons");
                    var offMap = (Button) units.get(1);
                    assertTrue(offMap.isVisible());
                    assertTrue(offMap.getText().endsWith(" ON"));
                    click(view, offMap);
                    assertFalse(session.coolingEnabled("OTHER-FAN"));
                    click(view, tab);
                    click(view, supply);
                    assertEquals(0, session.coolingActive(CoolingUnitType.SUPPLY));
                }
            }
        }
    }

    private void resize(RuntimeView view, PApplet sketch, int width, int height) {
        sketch.width = width;
        sketch.height = height;
        mouse(view, MouseEvent.MOVE, 0, 0);
    }

    private void click(RuntimeView view, Button button) {
        var bounds = button.getTooltipBounds();
        mouse(view, MouseEvent.PRESS, bounds.centerX(), bounds.centerY());
        mouse(view, MouseEvent.RELEASE, bounds.centerX(), bounds.centerY());
    }

    private void mouse(RuntimeView view, int action, float x, float y) {
        view.mouseEvent(new MouseEvent(this, 0, action, 0, Math.round(x), Math.round(y), PApplet.LEFT, 1));
    }

    private Object field(Object object,String name) throws Exception { var field=object.getClass().getDeclaredField(name);field.setAccessible(true);return field.get(object); }
    private void click(CoolingRoomPanel panel, TooltipBounds bounds) {
        for (var type : List.of(com.cpz.processing.controls.core.input.PointerEvent.Type.PRESS,com.cpz.processing.controls.core.input.PointerEvent.Type.RELEASE)) {
            var e=new com.cpz.processing.controls.core.input.PointerEvent(type,bounds.centerX(),bounds.centerY());
            panel.pointer(e);
        }
    }
}
