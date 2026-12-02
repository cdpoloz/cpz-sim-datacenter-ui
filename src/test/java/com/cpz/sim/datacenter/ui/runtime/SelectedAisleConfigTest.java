package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.sim.datacenter.config.json.JsonDatacenterConfigLoader;
import com.cpz.sim.datacenter.model.RackLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static com.cpz.sim.datacenter.ui.runtime.SelectedAisleConfig.ArrowDirection.*;
import static org.junit.jupiter.api.Assertions.*;

class SelectedAisleConfigTest {
    @TempDir Path temp;
    private final RuntimeTestApplet sketch = new RuntimeTestApplet(1920, 993);

    @Test void defaultsToTopWhenFileParameterOrAisleIsMissing() throws IOException {
        var absent = SelectedAisleConfig.load(sketch, temp.resolve("missing.json").toString());
        assertEquals(TOP, absent.airflowArrowDirection("HA01"));
        assertEquals(TOP, load("{}").airflowArrowDirection("HA01"));
        assertEquals(TOP, load("""
                {"airflowArrowDirectionByAisle":{"HA02":"BOTTOM"}}
                """).airflowArrowDirection("HA01"));
    }

    @Test void reportsInvalidValuesWithTheFieldAndFile() {
        var field = "airflowArrowDirectionByAisle";
        var invalidMap = assertThrows(IllegalArgumentException.class, () -> load("""
                {"airflowArrowDirectionByAisle":[]}
                """));
        assertTrue(invalidMap.getMessage().contains(field));
        assertTrue(invalidMap.getMessage().contains("expected an object"));

        for (String value : new String[]{"\"SIDEWAYS\"", "17", "null"}) {
            var invalidDirection = assertThrows(IllegalArgumentException.class, () -> load("""
                    {"airflowArrowDirectionByAisle":{"HA02":%s}}
                    """.formatted(value)));
            assertTrue(invalidDirection.getMessage().contains(field + ".HA02"));
            assertTrue(invalidDirection.getMessage().contains(temp.resolve("selectedAisle.json").toString()));
            assertTrue(invalidDirection.getMessage().contains("Expected TOP, BOTTOM or BOTH"));
        }
    }

    @Test void appliesTheDisplayedAisleDirectionWhenNavigatingAndSelectingRacks() throws Exception {
        var config = load("""
                {"airflowArrowDirectionByAisle":{"HA01":"TOP","HA02":"BOTTOM","HA03":"BOTH"}}
                """);
        assertEquals(TOP, config.airflowArrowDirection("HA01"));
        assertEquals(BOTTOM, config.airflowArrowDirection("HA02"));
        assertEquals(BOTH, config.airflowArrowDirection("HA03"));

        var definition = new JsonDatacenterConfigLoader().load(Path.of("data/config/datacenter.json"));
        var room = new RoomMap(definition.layout());
        var selection = new AisleSelection(room, config);
        var layout = new RuntimeLayout(sketch.width, sketch.height);
        var bounds = layout.aisleOperation(sketch.width, sketch.height).perspective();

        selection.selectRack(room.initialRack());
        assertEquals("HA01", selection.selected().code());
        var top = selection.perspective(layout, sketch.width, sketch.height);
        assertEquals(4, top.floorArrows().size());
        top.floorArrows().forEach(arrow -> assertTrue(arrow.tip().y() < arrow.tail().y()));

        selection.change(1);
        assertEquals("HA02", selection.selected().code());
        var bottom = selection.perspective(layout, sketch.width, sketch.height);
        var baseline = AislePerspective.project(room, selection.selected().columns(), bounds);
        assertEquals(baseline.floorArrows().stream().map(arrow ->
                new AislePerspective.Arrow(arrow.tip(), arrow.tail(), arrow.headWidth())).toList(), bottom.floorArrows());
        bottom.floorArrows().forEach(arrow -> assertTrue(arrow.tip().y() > arrow.tail().y()));
        assertEquals(baseline.sideArrows(), bottom.sideArrows());

        selection.selectRack(new RackLocation("C04", "R01"));
        assertEquals("HA03", selection.selected().code());
        var both = selection.perspective(layout, sketch.width, sketch.height);
        float midpoint = both.floor().center().y();
        int upperCount = 0;
        int lowerCount = 0;
        for (var arrow : both.floorArrows()) {
            float center = (arrow.tip().y() + arrow.tail().y()) / 2;
            if (center < midpoint) {
                assertTrue(arrow.tip().y() < arrow.tail().y());
                upperCount++;
            } else {
                assertTrue(arrow.tip().y() > arrow.tail().y());
                lowerCount++;
            }
        }
        assertEquals(2, upperCount);
        assertEquals(2, lowerCount);
    }

    private SelectedAisleConfig load(String json) throws IOException {
        var path = Files.writeString(temp.resolve("selectedAisle.json"), json);
        return SelectedAisleConfig.load(sketch, path.toString());
    }
}
