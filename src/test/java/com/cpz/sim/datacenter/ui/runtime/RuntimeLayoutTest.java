package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.geometry.ControlBounds;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RuntimeLayoutTest {
    @Test void areasAndControlsFitWithoutOverlappingAcrossAspectRatios() {
        for (int[] size : new int[][]{{1920, 993}, {1280, 720}, {800, 800}}) {
            var layout = new RuntimeLayout(size[0], size[1]);
            var areas = RuntimeLayout.Area.values();
            for (int i = 0; i < areas.length; i++) {
                var b = layout.resolve(areas[i], size[0], size[1]);
                assertTrue(b.x() > 0 && b.y() > 0);
                assertTrue(b.x() + b.width() < size[0] && b.y() + b.height() < size[1]);
                for (var control : new com.cpz.processing.controls.controls.geometry.ControlBounds[]{layout.titleBounds(areas[i]), layout.contentBounds(areas[i])}) {
                    var c = control.resolve(size[0], size[1]);
                    assertTrue(c.x() >= b.x() && c.y() >= b.y());
                    assertTrue(c.x() + c.width() <= b.x() + b.width() + .01f);
                    assertTrue(c.y() + c.height() <= b.y() + b.height() + .01f);
                }
                for (int j = i + 1; j < areas.length; j++) {
                    var c = layout.resolve(areas[j], size[0], size[1]);
                    assertTrue(b.x() + b.width() <= c.x() + .01f || c.x() + c.width() <= b.x() + .01f
                            || b.y() + b.height() <= c.y() + .01f || c.y() + c.height() <= b.y() + .01f);
                }
            }
        }
    }
    @Test void bodyPanelsLeaveTheOuterFrameAndFooterClear() {
        for (int[] size : new int[][]{{1920, 1014}, {1600, 828}, {1200, 828}, {3000, 993}}) {
            int width = size[0], height = size[1];
            var layout = new RuntimeLayout(width, height);
            var footer = layout.resolve(RuntimeLayout.Area.FOOTER, width, height);
            for (var area : java.util.List.of(RuntimeLayout.Area.SELECTED_AISLE, RuntimeLayout.Area.SELECTED_RACK,
                    RuntimeLayout.Area.SUMMARY, RuntimeLayout.Area.TRENDS, RuntimeLayout.Area.ALERTS)) {
                var bounds = layout.resolve(area, width, height);
                // The 3 px artwork stroke is centred on the outer path in the design canvas.
                assertTrue(bounds.x() > width * 89f / 3840, area.name());
                assertTrue(bounds.x() + bounds.width() < width * 3752f / 3840, area.name());
                assertTrue(bounds.y() + bounds.height() < footer.y() - height * .01f, area.name());
            }
        }
    }
    @Test void relativeDimensionsResolveAgainstHeight() {
        var bounds = new RuntimeLayout(1920, 993).bounds(RuntimeLayout.Area.ROOM);
        var a = bounds.resolve(1920, 993);
        var b = bounds.resolve(3000, 993);
        assertEquals(a.width(), b.width(), .001f);
        assertEquals(a.height(), b.height(), .001f);
        assertEquals(a.x() / 1920, b.x() / 3000, .00001f);
    }
    @Test void selectedAisleMovesCloserToTheRoomWithoutChangingItsWidth() {
        for (int[] size : new int[][]{{1920, 993}, {1600, 828}, {800, 800}}) {
            int width = size[0], height = size[1];
            var layout = new RuntimeLayout(width, height);
            var room = layout.resolve(RuntimeLayout.Area.ROOM, width, height);
            var aisle = layout.resolve(RuntimeLayout.Area.SELECTED_AISLE, width, height);
            var rack = layout.resolve(RuntimeLayout.Area.SELECTED_RACK, width, height);
            assertEquals(room.y(), aisle.y(), .001f);
            assertEquals(room.height(), aisle.height(), .001f);
            float shift = 9f / 1011 * height;
            float originalLeft = room.x() + room.width() + layout.spacing(height);
            assertEquals(originalLeft - shift, aisle.x(), .001f);
            assertTrue(aisle.x() > room.x() + room.width());
            float originalWidth = rack.x() - layout.spacing(height) - originalLeft;
            assertEquals(originalWidth * .946f, aisle.width(), .001f);
            assertEquals(layout.spacing(height) + originalWidth * .054f + shift,
                    rack.x() - aisle.x() - aisle.width(), .001f);
        }
    }
    @Test void aisleChartAndPerspectiveKeepTheirPositionsWithinTheTranslatedPanel() {
        var room = RoomMap.load();
        for (int[] size : new int[][]{{1920, 1011}, {1600, 828}, {800, 800}}) {
            var layout = new RuntimeLayout(size[0], size[1]);
            var panel = layout.resolve(RuntimeLayout.Area.SELECTED_AISLE, size[0], size[1]);
            var operation = layout.aisleOperation(size[0], size[1]);
            var perspective = operation.perspective();
            var strip = operation.strip();

            assertEquals(panel.x() + panel.width() * (.675f / .946f), strip.x(), .001f);
            assertEquals(panel.width() * (.271f / .946f), strip.width(), .001f);
            assertEquals(panel.x() + panel.width(), strip.x() + strip.width(), .001f);
            assertEquals(panel.x() + panel.width() * .035f, perspective.x(), .001f);
            assertEquals(panel.width() * .659f, perspective.width(), .001f);
            assertEquals(perspective.y(), strip.y(), .001f);
            assertEquals(perspective.height(), strip.height(), .001f);
            assertEquals(operation.footer().y(), strip.y() + strip.height(), .001f);

            var wallAisle = AislePerspective.project(room, java.util.List.of("C01"), perspective);
            assertFalse(wallAisle.rows().isEmpty());
            for (var label : wallAisle.rows()) {
                assertTrue(label.textAnchor().x() + label.width() < strip.x());
            }
            for (var arrow : wallAisle.sideArrows()) {
                assertTrue(Math.max(arrow.tail().x(), arrow.tip().x()) < strip.x());
            }
        }
    }

    @Test void aisleNavigationMovesWithThePanelAtEachCanvasSize() {
        var configured = ControlBounds.relative(.635537239583f, .09844612286f, .01533f, .01544f);
        for (int[] size : new int[][]{{1920, 1011}, {1600, 828}, {800, 800}}) {
            int width = size[0], height = size[1];
            var layout = new RuntimeLayout(width, height);
            var expected = configured.resolve(width, height);
            var actual = layout.aisleNavigationBounds(configured, width, height).resolve(width, height);
            assertEquals(expected.x() - 9f / 1011 * height, actual.x(), .001f);
            assertEquals(expected.y(), actual.y(), .001f);
            assertEquals(expected.width(), actual.width(), .001f);
            assertEquals(expected.height(), actual.height(), .001f);
        }
    }

    @Test void footerPlaybackTracksClassicAnchorsAndFitsArtwork() throws Exception {
        var toggles = processing.data.JSONObject.parse(java.nio.file.Files.readString(
                java.nio.file.Path.of("data/config/toggles.json"))).getJSONArray("controls");
        processing.data.JSONObject play = null;
        for (int i = 0; i < toggles.size(); i++) {
            if ("tglPlay".equals(toggles.getJSONObject(i).getString("code")))
                play = toggles.getJSONObject(i).getJSONObject("bounds");
        }
        assertNotNull(play);
        var speeds = processing.data.JSONObject.parse(java.nio.file.Files.readString(
                java.nio.file.Path.of("data/config/buttonsPlay.json"))).getJSONArray("controls");
        for (int[] size : new int[][]{{1600,828}, {1920,993}, {1920,1014}, {800,800}}) {
            var layout = new RuntimeLayout(size[0], size[1]);
            for (int i = 0; i < 3; i++) {
                var expected = i == 0 ? play : speeds.getJSONObject(i-1).getJSONObject("bounds");
                var b = layout.playbackBounds(i,size[0],size[1]).resolve(size[0],size[1]);
                assertEquals(expected.getFloat("x") * size[0], b.x(), .001f);
                assertEquals(expected.getFloat("y") * size[1], b.y(), .001f);
                assertEquals(b.width(), b.height(), .001f);
                assertTrue(b.x()-b.width()/2 > .853f*size[0]);
                assertTrue(b.x()+b.width()/2 < .964f*size[0]);
                assertTrue(b.y()-b.height()/2 > .920f*size[1]);
                assertTrue(b.y()+b.height()/2 < .974f*size[1]);
            }
        }
    }
}
