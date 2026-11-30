package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.geometry.ControlBounds;
import com.cpz.sim.datacenter.config.definition.DatacenterDefinition;
import com.cpz.sim.datacenter.config.json.JsonDatacenterConfigLoader;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RoomExhaustPlacementTest {
    private static final Path CONFIG = Path.of("data/config/datacenter.json");
    private static final String WEST = "EXHAUST-C01";
    private static final String INNER = "EXHAUST-C02-C03";
    private static final int WIDTH = 1920, HEIGHT = 1014;
    private final ObjectMapper mapper = new ObjectMapper();
    @TempDir Path tempDir;

    @Test void demoUsesAllFiveUpperMouthsAndKeepsSupplyClearAfterResize() throws Exception {
        var definition = new JsonDatacenterConfigLoader().load(CONFIG);
        var room = new RoomMap(definition.layout());
        for (var size : new int[][]{{1920, 1014}, {1280, 800}, {1120, 760}, {800, 800}}) {
            int width = size[0], height = size[1];
            var geometry = room.geometry(new RuntimeLayout(width, height), width, height);
            var supply = RoomSupplyPlacement.resolve(definition.cooling(), geometry, width, height);
            var exhaust = RoomExhaustPlacement.resolve(definition.cooling(), room, geometry, supply, width, height);
            assertEquals(5, exhaust.size());
            assertEquals(4, supply.size());
            for (var expected : Map.of(WEST, List.of("C01"), INNER, List.of("C02", "C03"),
                    "EXHAUST-C04-C05", List.of("C04", "C05"), "EXHAUST-C06-C07", List.of("C06", "C07"),
                    "EXHAUST-C08", List.of("C08")).entrySet()) {
                var fan = exhaust.get(expected.getKey()).resolve(width, height);
                var pair = expected.getValue();
                var col = geometry.columns().get(pair.getFirst()).resolve(width, height);
                float outlineWidth = RoomMap.columnOutlineWidth(col.width());
                float left = col.x() + (col.width() + outlineWidth) / 2;
                float exterior = geometry.columns().get("C01").resolve(width, height).x() - .044f * width;
                float right = col.x() + col.width() + exterior;
                if (pair.size() == 2) {
                    var next = geometry.columns().get(pair.getLast()).resolve(width, height);
                    right = next.x() + (next.width() - outlineWidth) / 2;
                } else if (expected.getKey().equals(WEST)) {
                    left = .044f * width;
                    right = col.x() + (col.width() - outlineWidth) / 2;
                }
                assertEquals((left + right) / 2, fan.x(), .001f, expected.getKey());
                assertTrue(fan.x() - fan.width() / 2 > left, expected.getKey());
                assertTrue(fan.x() + fan.width() / 2 < right, expected.getKey());
                assertEquals(col.y() + col.height() * .42f, fan.y(), .001f, expected.getKey());
                assertTrue(fan.y() + fan.height() / 2 < col.y() + col.height(), expected.getKey());
                assertEquals(fan.width(), fan.height(), expected.getKey());
                for (var bounds : supply.values()) {
                    var other = bounds.resolve(width, height);
                    assertTrue(Math.abs(fan.y() - other.y()) > (fan.height() + other.height()) / 2);
                }
            }
        }
        assertTrue(exhaust(definition, 320, 240).isEmpty());
    }

    @Test void movingBothPeaksToTheOtherEndMovesTheRenamedUnitToTheLowerMouth() throws Exception {
        var json = (ObjectNode) mapper.readTree(CONFIG.toFile());
        var unit = (ObjectNode) json.at("/cooling/exhaustUnits/1");
        String code = "Renamed fan";
        unit.put("code", code);
        for (var column : List.of("C02", "C03")) {
            var top = influence(unit, "ZONE-" + column + "-TOP");
            var bottom = influence(unit, "ZONE-" + column + "-BOTTOM");
            var peak = top.get("weight");
            top.set("weight", bottom.get("weight"));
            bottom.set("weight", peak);
        }
        var definition = load(json, "lower");
        var geometry = new RoomMap(definition.layout()).geometry(new RuntimeLayout(WIDTH, HEIGHT), WIDTH, HEIGHT);
        var fans = exhaust(definition, WIDTH, HEIGHT);
        assertEquals(5, fans.size());
        assertFalse(fans.containsKey(INNER));
        var moved = fans.get(code).resolve(WIDTH, HEIGHT);
        var original = exhaust(new JsonDatacenterConfigLoader().load(CONFIG), WIDTH, HEIGHT)
                .get(INNER).resolve(WIDTH, HEIGHT);
        assertEquals(original.x(), moved.x(), .001f);
        var last = geometry.rows().get("R12").resolve(WIDTH, HEIGHT);
        assertTrue(moved.y() - moved.height() / 2 > last.y() + last.height() / 2);
        assertTrue(moved.y() + moved.height() / 2 < RoomMapArtwork.legendTop(HEIGHT));
    }

    @Test void lowerLeftFanStaysBetweenTheLastRowAndTheLegendAfterResize() throws Exception {
        var json = (ObjectNode) mapper.readTree(CONFIG.toFile());
        var unit = (ObjectNode) json.at("/cooling/exhaustUnits/0");
        var top = influence(unit, "ZONE-C01-TOP");
        var bottom = influence(unit, "ZONE-C01-BOTTOM");
        var peak = top.get("weight");
        top.set("weight", bottom.get("weight"));
        bottom.set("weight", peak);
        var definition = load(json, "lower-left");
        var room = new RoomMap(definition.layout());
        for (var size : new int[][]{{1920, 1014}, {1120, 760}, {800, 800}}) {
            int width = size[0], height = size[1];
            var geometry = room.geometry(new RuntimeLayout(width, height), width, height);
            var last = geometry.rows().get("R12").resolve(width, height);
            float rowBottom = last.y() + last.height() / 2;
            float separator = 1147f / 1986 * height;
            var fan = exhaust(definition, width, height).get(WEST).resolve(width, height);
            var first = geometry.columns().get("C01").resolve(width, height);
            assertEquals((RoomMap.rowLabelRight(width) + RoomFanPlacement.outlineLeft(first)) / 2, fan.x(), .001f);
            assertEquals((rowBottom + separator) / 2, fan.y(), .001f);
            assertTrue(fan.y() - fan.height() / 2 > rowBottom);
            assertTrue(fan.y() + fan.height() / 2 < separator);
        }
    }

    @Test void separatedBothEndAndInteriorMaximaRemainInCooling() throws Exception {
        var json = (ObjectNode) mapper.readTree(CONFIG.toFile());
        var unit = (ObjectNode) json.at("/cooling/exhaustUnits/1");
        var top = influence(unit, "ZONE-C03-TOP");
        var bottom = influence(unit, "ZONE-C03-BOTTOM");
        var peak = top.get("weight");
        top.set("weight", bottom.get("weight"));
        bottom.set("weight", peak);
        assertMissingInner(load(json, "opposite-peaks"));

        // Equal positive weights across the full aisle touch both mouths in one continuous tract.
        unit.withArray("influences").forEach(influence -> ((ObjectNode) influence).put("weight", .1));
        assertMissingInner(load(json, "continuous-peaks"));

        unit.withArray("influences").forEach(influence -> ((ObjectNode) influence).put("weight", .05));
        influence(unit, "ZONE-C02-CENTER").put("weight", .3);
        influence(unit, "ZONE-C03-CENTER").put("weight", .3);
        assertMissingInner(load(json, "interior-peaks"));
    }

    @Test void coverageMustMatchTheAisleInTheActiveLayout() throws Exception {
        var json = (ObjectNode) mapper.readTree(CONFIG.toFile());
        var aisle = (ObjectNode) json.at("/layout/hotAisles/1");
        aisle.withArray("columns").remove(1);
        assertMissingInner(load(json, "changed-aisle"));
    }

    @Test void exhaustCollisionsLeaveTheExistingControlAvailable() throws Exception {
        var json = (ObjectNode) mapper.readTree(CONFIG.toFile());
        var units = json.withObject("/cooling").withArray("exhaustUnits");
        units.add(((ObjectNode) units.get(0)).deepCopy().put("code", "Second west fan"));
        var definition = load(json, "collision");
        var fans = exhaust(definition, WIDTH, HEIGHT);
        assertEquals(4, fans.size());
        assertFalse(fans.containsKey(WEST));
        assertFalse(fans.containsKey("Second west fan"));

        var room = new RoomMap(definition.layout());
        var geometry = room.geometry(new RuntimeLayout(WIDTH, HEIGHT), WIDTH, HEIGHT);
        var occupied = Map.of("Existing supply", fans.get(INNER));
        var remaining = RoomExhaustPlacement.resolve(definition.cooling(), room, geometry, occupied, WIDTH, HEIGHT);
        assertEquals(3, remaining.size());
        assertFalse(remaining.containsKey(INNER));
    }

    private void assertMissingInner(DatacenterDefinition definition) {
        var fans = exhaust(definition, WIDTH, HEIGHT);
        assertEquals(4, fans.size());
        assertFalse(fans.containsKey(INNER));
    }

    private static Map<String, ControlBounds> exhaust(DatacenterDefinition definition, int width, int height) {
        var room = new RoomMap(definition.layout());
        var geometry = room.geometry(new RuntimeLayout(width, height), width, height);
        var supply = RoomSupplyPlacement.resolve(definition.cooling(), geometry, width, height);
        return RoomExhaustPlacement.resolve(definition.cooling(), room, geometry, supply, width, height);
    }

    private DatacenterDefinition load(ObjectNode json, String name) throws Exception {
        var path = tempDir.resolve(name + ".json");
        mapper.writeValue(path.toFile(), json);
        return new JsonDatacenterConfigLoader().load(path);
    }

    private static ObjectNode influence(ObjectNode unit, String code) {
        for (var influence : unit.withArray("influences")) {
            if (influence.get("zoneCode").asText().equals(code)) return (ObjectNode) influence;
        }
        throw new IllegalArgumentException("Unknown influence: " + code);
    }
}
