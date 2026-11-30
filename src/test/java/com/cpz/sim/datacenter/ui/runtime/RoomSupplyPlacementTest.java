package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.geometry.ResolvedBounds;
import com.cpz.sim.datacenter.config.definition.DatacenterDefinition;
import com.cpz.sim.datacenter.config.json.JsonDatacenterConfigLoader;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RoomSupplyPlacementTest {
    private static final Path CONFIG = Path.of("data/config/datacenter.json");
    private static final String FIRST_FAN = "SUPPLY-C01-C02";
    private final ObjectMapper mapper = new ObjectMapper();
    @TempDir Path tempDir;

    @Test void demoPlacesAllFourFansInTheirGapsAtTheMiddleRowsAfterResize() throws Exception {
        var definition = new JsonDatacenterConfigLoader().load(CONFIG);
        for (var size : new int[][]{{1920, 1014}, {1280, 800}, {800, 800}}) {
            int width = size[0], height = size[1];
            var geometry = geometry(definition, width, height);
            var fans = RoomSupplyPlacement.resolve(definition.cooling(), geometry, width, height);
            assertEquals(4, fans.size());
            for (var pair : Map.of("SUPPLY-C01-C02", "C01", "SUPPLY-C03-C04", "C03",
                    "SUPPLY-C05-C06", "C05", "SUPPLY-C07-C08", "C07").entrySet()) {
                var left = geometry.columns().get(pair.getValue()).resolve(width, height);
                var fan = fans.get(pair.getKey()).resolve(width, height);
                assertEquals(left.x() + left.width(), fan.x(), .001f);
                assertTrue(fan.x() - fan.width() / 2 > left.x() + (left.width() + RoomMap.columnOutlineWidth(left.width())) / 2);
                assertEquals(rowMidpoint(geometry, width, height, "R06", "R07"), fan.y(), .001f);
                assertEquals(fan.width(), fan.height());
                for (var placement : geometry.racks()) {
                    ResolvedBounds rack = placement.bounds().resolve(width, height);
                    assertTrue(Math.abs(fan.x() - rack.x()) > (fan.width() + rack.width()) / 2);
                }
            }
        }
        var tiny = geometry(definition, 320, 240);
        assertTrue(RoomSupplyPlacement.resolve(definition.cooling(), tiny, 320, 240).isEmpty());
    }

    @Test void changedInfluencesMoveRenamedFanAndSeparatedPeaksSuppressIt() throws Exception {
        var json = (ObjectNode) mapper.readTree(CONFIG.toFile());
        var supply = (ObjectNode) json.at("/cooling/supplyUnits/0");
        String fanCode = "West fan";
        supply.put("code", fanCode);
        var influences = (ArrayNode) supply.get("influences");
        swapWeights(influences, "ZONE-C01-CENTER", "ZONE-C01-TOP");
        swapWeights(influences, "ZONE-C02-CENTER", "ZONE-C02-TOP");

        int width = 1920, height = 1014;
        var moved = load(json, "moved.json");
        var geometry = geometry(moved, width, height);
        var fans = RoomSupplyPlacement.resolve(moved.cooling(), geometry, width, height);
        assertFalse(fans.containsKey(FIRST_FAN));
        var fan = fans.get(fanCode).resolve(width, height);
        assertEquals(rowMidpoint(geometry, width, height, "R01", "R03"), fan.y(), .001f);
        assertEquals(geometry.columns().get("C02").resolve(width, height).x(), fan.x(), .001f);

        swapWeights(influences, "ZONE-C02-TOP", "ZONE-C02-BOTTOM");
        var ambiguous = load(json, "ambiguous.json");
        var remaining = RoomSupplyPlacement.resolve(ambiguous.cooling(), geometry(ambiguous, width, height), width, height);
        assertEquals(3, remaining.size());
        assertFalse(remaining.containsKey(fanCode));
    }

    @Test void twoFansWithTheSamePositionAreBothOmitted() throws Exception {
        var json = (ObjectNode) mapper.readTree(CONFIG.toFile());
        var supplies = (ArrayNode) json.at("/cooling/supplyUnits");
        var duplicate = ((ObjectNode) supplies.get(0)).deepCopy().put("code", "Another west fan");
        supplies.add(duplicate);
        var definition = load(json, "collision.json");
        var fans = RoomSupplyPlacement.resolve(definition.cooling(), geometry(definition, 1920, 1014), 1920, 1014);
        assertEquals(3, fans.size());
        assertFalse(fans.containsKey(FIRST_FAN));
        assertFalse(fans.containsKey(duplicate.get("code").asText()));
    }

    private DatacenterDefinition load(ObjectNode json, String filename) throws Exception {
        Path path = tempDir.resolve(filename);
        mapper.writeValue(path.toFile(), json);
        return new JsonDatacenterConfigLoader().load(path);
    }

    private static RoomMap.Geometry geometry(DatacenterDefinition definition, int width, int height) {
        return new RoomMap(definition.layout()).geometry(new RuntimeLayout(width, height), width, height);
    }

    private static float rowMidpoint(RoomMap.Geometry geometry, int width, int height, String first, String last) {
        return (geometry.rows().get(first).resolve(width, height).y()
                + geometry.rows().get(last).resolve(width, height).y()) / 2;
    }

    private static void swapWeights(ArrayNode influences, String firstCode, String secondCode) {
        var first = findInfluence(influences, firstCode);
        var second = findInfluence(influences, secondCode);
        var weight = first.get("weight");
        first.set("weight", second.get("weight"));
        second.set("weight", weight);
    }

    private static ObjectNode findInfluence(ArrayNode influences, String code) {
        for (var influence : influences) {
            if (influence.get("zoneCode").asText().equals(code)) return (ObjectNode) influence;
        }
        throw new IllegalArgumentException("Unknown influence: " + code);
    }
}
