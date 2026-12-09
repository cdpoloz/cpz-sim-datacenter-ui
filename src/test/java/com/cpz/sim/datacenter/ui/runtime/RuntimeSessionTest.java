package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.button.Button;
import com.cpz.processing.controls.controls.config.ControlConfigLoader;
import com.cpz.processing.controls.controls.indicator.Indicator;
import com.cpz.processing.controls.controls.label.Label;
import com.cpz.sim.datacenter.ui.main.RuntimeSketch;
import com.cpz.sim.datacenter.config.json.JsonDatacenterConfigLoader;
import com.cpz.sim.datacenter.model.RackLocation;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import processing.core.PApplet;
import processing.event.KeyEvent;
import processing.event.MouseEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.Properties;
import static org.junit.jupiter.api.Assertions.*;

class RuntimeSessionTest {
    @TempDir Path temp;
    private Properties properties() throws Exception {
        var p = new Properties();
        try (var in = Files.newInputStream(Path.of("data/config.properties"))) { p.load(in); }
        return p;
    }
    @Test void timerPausesResumesAndChangesSpeedWithoutCatchup() throws Exception {
        long[] now = {0};
        var c = new RuntimeClock(properties(), () -> now[0]);
        assertFalse(c.running()); assertFalse(c.poll());
        c.toggle(); now[0] += 999_000_000; assertFalse(c.poll());
        now[0] += 1_000_000; assertTrue(c.poll()); assertFalse(c.poll());
        c.toggle(); now[0] += 100_000_000_000L; assertFalse(c.poll());
        c.change(1); assertEquals(2, c.factor()); assertFalse(c.running());
        c.toggle(); now[0] += 499_000_000; assertFalse(c.poll());
        now[0] += 1_000_000; assertTrue(c.poll());
        c.change(1); now[0] += 250_000_000; assertTrue(c.poll()); assertFalse(c.poll());
        for (int i = 0; i < 20; i++) c.change(1);
        assertFalse(c.canIncrease());
        for (int i = 0; i < 20; i++) c.change(-1);
        assertFalse(c.canDecrease());
    }
    @Test void rejectsInvalidTimerConfiguration() throws Exception {
        var p = properties(); p.setProperty("simulation.timer.speed-factors", "1,NaN");
        assertThrows(IllegalArgumentException.class, () -> new RuntimeClock(p, () -> 0));
        var missing = properties(); missing.setProperty("simulation.timer.initial-speed-factor", "3");
        assertThrows(IllegalArgumentException.class, () -> new RuntimeClock(missing, () -> 0));
    }
    @Test void backendModesProduceConsistentSnapshots() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        for (String mode : new String[]{"UTILIZATION_DRIVEN", "POWER_DRIVEN", "TEMPERATURE_DRIVEN"}) {
            var root = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(Path.of("data/config/datacenter.json").toFile());
            root.put("dataInputMode", mode);
            if (mode.equals("TEMPERATURE_DRIVEN")) { root.remove("rackCooling"); root.remove("roomAirTemperature"); }
            Path file = temp.resolve(mode + ".json"); mapper.writeValue(file.toFile(), root);
            var session = new RuntimeSession(new JsonDatacenterConfigLoader().load(file), properties());
            var initial = session.snapshot();
            assertEquals(96, initial.operationalSnapshot().rackCount());
            assertEquals(initial.tickIndex(), initial.operationalSnapshot().tickIndex());
            session.step();
            assertEquals(initial.tickIndex() + 1, session.snapshot().tickIndex());
            assertEquals(session.snapshot().tickIndex(), session.snapshot().operationalSnapshot().tickIndex());
            assertTrue(session.snapshot().operationalSnapshot().racks().containsKey(new com.cpz.sim.datacenter.model.RackLocation("C02", "R01")));
        }
    }
    @Test void rackProjectionDistinguishesIdentityAndMissingStates() {
        var a = new com.cpz.sim.datacenter.model.RackLocation("C01", "R01");
        var b = new com.cpz.sim.datacenter.model.RackLocation("C02", "R01");
        var range = new com.cpz.sim.datacenter.ui.simulation.TemperatureRange(20, 80);
        var cold = new com.cpz.sim.datacenter.snapshot.RackOperationalSnapshot(a, 1, 1, 0, 0, 0, 25, 25, 0);
        var hot = new com.cpz.sim.datacenter.snapshot.RackOperationalSnapshot(b, 1, 1, 0, 0, 0, 70, 70, 0);
        var empty = new com.cpz.sim.datacenter.snapshot.RackOperationalSnapshot(a, 0, 0, 0, 0, 0, Double.NaN, 20, Double.NaN);
        var offline = new com.cpz.sim.datacenter.snapshot.RackOperationalSnapshot(a, 1, 0, 0, 0, 0, Double.NaN, 20, Double.NaN);
        assertNotEquals(a, b); assertNotEquals(RackDisplay.color(cold, range), RackDisplay.color(hot, range));
        assertNotEquals(RackDisplay.color(empty, range), RackDisplay.color(offline, range));
        assertNotEquals(RackDisplay.color(offline, range), RackDisplay.color(null, range));
        assertTrue(Double.isNaN(RackDisplay.temperature(offline)));
        assertEquals(25, RackDisplay.temperature(cold));
    }
    @Test void groupsMatchDeclaredColumnsAcrossSteps() throws Exception {
        var definition = RoomMap.loadDefinition();
        var dc = new com.cpz.sim.datacenter.factory.DatacenterFactory().create(definition);
        var session = new RuntimeSession(definition, properties());
        for (int step = 0; step < 2; step++) {
            var snapshot = session.snapshot().operationalSnapshot();
            assertEquals(definition.layout().hotAisles().size(), snapshot.serverGroupCount());
            for (var aisle : definition.layout().hotAisles()) {
                var group = snapshot.getServerGroup(aisle.code());
                long expected = dc.getServers().stream().filter(server -> aisle.columns().contains(server.getLocation().column())).count();
                assertEquals(expected, group.installedServerCount());
                group.maximumTemperatureLocation().ifPresent(location -> assertTrue(aisle.columns().contains(location.column())));
            }
            session.step();
        }
    }
    @Test void viewRoutesRoomAndAisleClicksToSameRack() throws Exception {
        var definition = RoomMap.loadDefinition();
        var room = new RoomMap(definition.layout());
        var sketch = new RuntimeTestApplet(1920, 1014);
        var layout = new RuntimeLayout(sketch.width, sketch.height);
        var view = new RuntimeView(sketch, layout, null, room, new RuntimeSession(definition, properties()), new RuntimeClock(properties(), () -> 0));
        assertInitialSelection(view, room, "R01");
        var rack = new com.cpz.sim.datacenter.model.RackLocation("C02", "R01");
        var roomBounds = room.geometry(layout, sketch.width, sketch.height).racks().stream().filter(p -> p.rack().location().equals(rack)).findFirst().orElseThrow().bounds().resolve(sketch.width, sketch.height);
        click(view, roomBounds.x(), roomBounds.y()); assertEquals(rack, room.selected());
        var selection = new AisleSelection(room); selection.selectRack(rack);
        var target = new com.cpz.sim.datacenter.model.RackLocation("C03", "R01");
        var perspective = selection.perspective(layout, sketch.width, sketch.height);
        var right = perspective.racks().stream().filter(face -> face.location().equals(target)).findFirst().orElseThrow();
        var edge = right.top().a().interpolate(right.top().d(), .5f).interpolate(right.top().center(), .1f);
        click(view, edge.x(), edge.y());
        assertEquals(target, room.selected());
        assertEquals("C03-R01", field(field(view, "rackPanel"), "rackCode"));
        var floor = perspective.floor().center();
        click(view, floor.x(), floor.y());
        assertEquals(target, room.selected());
        var left = perspective.racks().stream().filter(face -> face.location().equals(rack)).findFirst().orElseThrow();
        var face = left.side().center();
        click(view, face.x(), face.y());
        assertEquals(rack, room.selected());
        sketch.width = 800; sketch.height = 800;
        view.mouseEvent(new MouseEvent(this, 0, MouseEvent.MOVE, 0, 0, 0, 0, 0));
        assertEquals(rack, room.selected());
        var resizedLayout = new RuntimeLayout(800, 800);
        var resizedSelection = new AisleSelection(room); resizedSelection.selectRack(rack);
        var resized = resizedSelection.perspective(resizedLayout, 800, 800).racks().stream()
                .filter(placement -> placement.location().equals(target)).findFirst().orElseThrow().top().center();
        click(view, resized.x(), resized.y()); assertEquals(target, room.selected());
    }

    @Test void overlappingAisleNavigationButtonsConsumeOnePress() throws Exception {
        var definition = RoomMap.loadDefinition();
        var room = new RoomMap(definition.layout());
        var sketch = new RuntimeTestApplet(800, 800);
        var props = properties();
        var controls = new ControlConfigLoader(sketch).load("data/config/buttonsAisleNavigation.json");
        var previous = ((Button) controls.get("btnPreviousAisle")).getTooltipBounds();
        var next = ((Button) controls.get("btnNextAisle")).getTooltipBounds();
        float shift = 9f / 1011 * sketch.height;
        float overlapX = (previous.centerX() + next.centerX()) / 2;
        assertTrue(overlapX < previous.centerX() + previous.width() / 2);
        assertTrue(overlapX > next.centerX() - next.width() / 2);

        try (var view = new RuntimeView(sketch, new RuntimeLayout(sketch.width, sketch.height), null, room,
                new RuntimeSession(definition, props), new RuntimeClock(props, () -> 0))) {
            var aisle = (AisleSelection) field(view, "aisle");
            click(view, next.centerX() - shift, next.centerY());
            assertEquals("C02–C03", aisle.columnName());
            click(view, overlapX - shift, next.centerY());
            assertEquals("C04–C05", aisle.columnName());
            click(view, previous.centerX() - shift, previous.centerY());
            assertEquals("C02–C03", aisle.columnName());

            sketch.width = 1920;
            sketch.height = 1011;
            var resizedNext = ((Button) controls.get("btnNextAisle")).getTooltipBounds();
            click(view, resizedNext.centerX(), resizedNext.centerY());
            assertEquals("C02–C03", aisle.columnName());
            click(view, resizedNext.centerX() - 9, resizedNext.centerY());
            assertEquals("C04–C05", aisle.columnName());
        }
    }

    @Test void viewStartsWithTheFirstRackInMapOrderWhenThePreferredRackIsMissing() throws Exception {
        var mapper = new ObjectMapper();
        var json = (ObjectNode) mapper.readTree(Path.of("data/config/datacenter.json").toFile());
        removePreferredRack((ArrayNode) json.at("/layout/racks"), "code");
        removePreferredRack(json.withArray("servers"), "rackCode");
        removePreferredRack((ArrayNode) json.at("/rackCooling/units"), "rackCode");
        json.at("/cooling/zones").forEach(zone -> {
            if (zone.path("code").asText().equals("ZONE-C01-TOP")) ((ArrayNode) zone.get("rackCodes")).remove(0);
        });
        var path = temp.resolve("without-preferred-rack.json");
        mapper.writeValue(path.toFile(), json);
        var definition = new JsonDatacenterConfigLoader().load(path);
        var room = new RoomMap(definition.layout());
        var sketch = new RuntimeTestApplet(1920, 1014);
        var props = properties();
        try (var view = new RuntimeView(sketch, new RuntimeLayout(sketch.width, sketch.height), null, room,
                new RuntimeSession(definition, props), new RuntimeClock(props, () -> 0))) {
            assertInitialSelection(view, room, "R02");
        }
    }

    private static void removePreferredRack(ArrayNode entries, String rackField) {
        for (int i = entries.size() - 1; i >= 0; i--) {
            var entry = entries.get(i);
            if (entry.path("column").asText().equals("C01") && entry.path(rackField).asText().equals("R01")) {
                entries.remove(i);
            }
        }
    }

    private static void assertInitialSelection(RuntimeView view, RoomMap room, String rack) throws Exception {
        assertEquals(new RackLocation("C01", rack), room.selected());
        var aisle = (AisleSelection) field(view, "aisle");
        assertEquals("HA01", aisle.selected().code());
        assertEquals("C01", aisle.columnName());
        assertEquals("C01-" + rack, field(field(view, "rackPanel"), "rackCode"));
    }

    private static Object field(Object object, String name) throws Exception {
        var field = object.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(object);
    }

    @Test void processingKeysUseReleaseCodesAndUpdatePlaybackOnceWithinBounds() throws Exception {
        var properties = properties();
        var definition = RoomMap.loadDefinition();
        var session = new RuntimeSession(definition, properties);
        var clock = new RuntimeClock(properties, () -> 0);
        var room = new RoomMap(definition.layout());
        var canvas = new RuntimeTestApplet(1920, 993);
        var layout = new RuntimeLayout(canvas.width, canvas.height);
        try (var view = new RuntimeView(canvas, layout, null, room, session, clock)) {
            var sketch = keyboardSketch(view);
            var snapshot = session.snapshot();
            var rack = room.selected();
            var status = (Label) field(view, "footerValueLabel");
            sketch.postEvent(key(KeyEvent.PRESS, ' ', 32, 0));
            sketch.postEvent(key(KeyEvent.TYPE, ' ', 0, 0));
            sketch.postEvent(new KeyEvent(this, 0, KeyEvent.RELEASE, 0, ' ', 32, true));
            assertFalse(clock.running());
            sketch.postEvent(key(KeyEvent.RELEASE, ' ', 32, KeyEvent.CTRL));
            assertTrue(clock.running());
            assertEquals("Running x1", status.getText());

            sketch.postEvent(key(KeyEvent.RELEASE, '+', 61, KeyEvent.SHIFT));
            sketch.postEvent(key(KeyEvent.RELEASE, '-', 45, 0));
            sketch.postEvent(key(KeyEvent.RELEASE, (char) PApplet.CODED, PApplet.RIGHT, 0));
            assertEquals(1, clock.factor());
            assertEquals(rack, room.selected());

            sketch.postEvent(key(KeyEvent.PRESS, '+', 139, 0));
            sketch.postEvent(new KeyEvent(this, 0, KeyEvent.RELEASE, 0, '+', 139, true));
            assertEquals(1, clock.factor());
            sketch.postEvent(key(KeyEvent.RELEASE, '+', 139, KeyEvent.ALT));
            assertEquals("Running x2", status.getText());
            sketch.postEvent(key(KeyEvent.RELEASE, ' ', 32, 0));
            assertEquals("Stopped x2", status.getText());

            for (int i = 0; i < 10; i++) sketch.postEvent(key(KeyEvent.RELEASE, '-', 140, 0));
            assertEquals("Stopped x0.5", status.getText());
            assertFalse(clock.canDecrease());
            for (int i = 0; i < 10; i++) sketch.postEvent(key(KeyEvent.RELEASE, '+', 139, 0));
            assertEquals("Stopped x16", status.getText());
            assertFalse(clock.canIncrease());
            assertSame(snapshot, session.snapshot());
        }
    }

    @Test void heldCharacterLightsTheEnabledSpeedIndicatorWithoutChangingPlayback() throws Exception {
        var properties = properties();
        var definition = RoomMap.loadDefinition();
        var clock = new RuntimeClock(properties, () -> 0);
        var canvas = new RuntimeTestApplet(1920, 993);
        var layout = new RuntimeLayout(canvas.width, canvas.height);
        try (var view = new RuntimeView(canvas, layout, null, new RoomMap(definition.layout()),
                new RuntimeSession(definition, properties), clock)) {
            var plus = (Indicator) field(view, "keyboardPlayPlus");
            var minus = (Indicator) field(view, "keyboardPlayMinus");
            canvas.keyPressed = true;
            canvas.key = '+';
            canvas.keyCode = 61;
            view.updateKeyboardPlayIndicators();
            assertTrue(plus.isOn());
            assertFalse(minus.isOn());
            assertEquals(1, clock.factor());
            canvas.keyPressed = false;
            view.updateKeyboardPlayIndicators();
            assertFalse(plus.isOn());

            canvas.keyPressed = true;
            canvas.key = '-';
            view.updateKeyboardPlayIndicators();
            assertTrue(minus.isOn());
            view.handlePlaybackKeyReleased(140);
            view.updateKeyboardPlayIndicators();
            assertFalse(minus.isOn());
            assertEquals(.5, clock.factor());
        }
    }

    private RuntimeSketch keyboardSketch(RuntimeView view) throws ReflectiveOperationException {
        var sketch = new RuntimeSketch();
        sketch.noLoop();
        var viewField = RuntimeSketch.class.getDeclaredField("view");
        viewField.setAccessible(true);
        viewField.set(sketch, view);
        return sketch;
    }

    private KeyEvent key(int action, char character, int code, int modifiers) {
        return new KeyEvent(this, 0, action, modifiers, character, code);
    }

    @Test void initialAlertsOpenWhilePausedAndOutsideClickDoesNotSelectRack() throws Exception {
        var properties = properties();
        properties.setProperty("simulation.health.temperature.alert-threshold-celsius", "30");
        properties.setProperty("simulation.health.temperature.recovery-threshold-celsius", "25");
        var definition = RoomMap.loadDefinition();
        var session = new RuntimeSession(definition, properties);
        var clock = new RuntimeClock(properties, () -> 0);
        var room = new RoomMap(definition.layout());
        var sketch = new RuntimeTestApplet(1920, 993);
        var layout = new RuntimeLayout(sketch.width, sketch.height);
        var trigger = layout.alertTriggerBounds(sketch.width, sketch.height).resolve(sketch.width, sketch.height);
        var rack = room.geometry(layout, sketch.width, sketch.height).racks().get(1);
        var rackBounds = rack.bounds().resolve(sketch.width, sketch.height);
        var escape = new KeyEvent(this, 0, KeyEvent.PRESS, 0, PApplet.ESC, PApplet.ESC);

        try (var view = new RuntimeView(sketch, layout, null, room, session, clock)) {
            assertFalse(clock.running());
            click(view, trigger.x(), trigger.y());
            var alerts = (com.cpz.sim.datacenter.ui.ui.panel.AlertsPanelUpdater) field(view, "alertsPanel");
            assertTrue(alerts.isOpen(), "The initial snapshot must already provide overflow");
            var keyboard = keyboardSketch(view);
            keyboard.postEvent(key(KeyEvent.RELEASE, ' ', 32, 0));
            assertTrue(clock.running(), "Playback shortcuts still work while the alerts list is open");
            assertTrue(alerts.isOpen());
            keyboard.postEvent(escape);
            assertFalse(alerts.isOpen());
            assertEquals(0, keyboard.key, "Consumed Escape must suppress Processing's exit");
            assertTrue(clock.running());
            click(view, trigger.x(), trigger.y());
            click(view, rackBounds.x(), rackBounds.y());
            assertFalse(view.closeAlertsOnEscape(escape), "The outside click must close the list");
            assertEquals(new RackLocation("C01", "R01"), room.selected(), "The closing gesture must preserve the prior selection");
            click(view, rackBounds.x(), rackBounds.y());
            assertEquals(rack.rack().location(), room.selected());
        }
    }
    @Test void backendWithoutDeclaredAislesStillRuns() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var root = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(Path.of("data/config/datacenter.json").toFile());
        ((com.fasterxml.jackson.databind.node.ObjectNode) root.get("layout")).remove("hotAisles");
        var path = temp.resolve("no-aisles.json"); mapper.writeValue(path.toFile(), root);
        var definition = new JsonDatacenterConfigLoader().load(path);
        var session = new RuntimeSession(definition, properties());
        assertEquals(0, session.snapshot().operationalSnapshot().serverGroupCount());
        session.step(); assertEquals(96, session.snapshot().operationalSnapshot().rackCount());
    }
    private void click(RuntimeView view, float x, float y) {
        for (int action : new int[]{MouseEvent.PRESS, MouseEvent.RELEASE})
            view.mouseEvent(new MouseEvent(this, 0, action, 0, (int)x, (int)y, PApplet.LEFT, 1));
    }

}
