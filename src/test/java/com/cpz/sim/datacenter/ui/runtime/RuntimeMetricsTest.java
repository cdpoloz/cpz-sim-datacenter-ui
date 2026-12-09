package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.sim.datacenter.config.definition.HotAisleDefinition;
import com.cpz.sim.datacenter.config.json.JsonDatacenterConfigLoader;
import com.cpz.sim.datacenter.cooling.CoolingZoneDefinition;
import com.cpz.sim.datacenter.history.DatacenterSimulationStepSnapshot;
import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.sim.datacenter.model.ServerLocation;
import com.cpz.sim.datacenter.snapshot.DatacenterOperationalSnapshot;
import com.cpz.sim.datacenter.ui.main.Launcher;
import com.cpz.sim.datacenter.ui.ui.panel.GlobalOverviewPresentation;
import com.cpz.sim.datacenter.ui.ui.render.OverviewCardGraphs;
import processing.core.PApplet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RuntimeMetricsTest {
    @TempDir Path tmp;
    private RuntimeSession session(boolean coupled, boolean offline) throws Exception {
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        var root=(com.fasterxml.jackson.databind.node.ObjectNode)mapper.readTree(Path.of("data/config/datacenter.json").toFile());
        if(!coupled) { root.remove("roomAirTemperature"); root.remove("rackCooling"); }
        if(offline) for(var server:root.withArray("servers")) ((com.fasterxml.jackson.databind.node.ObjectNode)server).put("status","OFFLINE");
        var path=tmp.resolve("fixture-"+coupled+"-"+offline+".json");mapper.writeValue(path.toFile(),root);
        var properties=new Properties();try(var in=Files.newBufferedReader(Path.of("data/config.properties"))){properties.load(in);}
        return new RuntimeSession(new JsonDatacenterConfigLoader().load(path),properties);
    }
    @Test void aisleUsesBackendAggregateForDistinctAndSharedZones() throws Exception {
        var session=session(true,false);var snapshot=session.snapshot().coolingSnapshot().orElseThrow();
        String code=snapshot.zones().getFirst().zoneCode();
        var cross=new CoolingZoneDefinition(code,Set.of(new ServerLocation("NORTH","R01","S01"),new ServerLocation("NORTH","R02","S01"),new ServerLocation("SOUTH","R01","S01")));
        var aisle=new HotAisleDefinition("CUSTOM",List.of("NORTH"));
        var projected=RuntimeMetrics.aisle(aisle,List.of(cross),Optional.of(snapshot));
        assertEquals(List.of(code),projected.zones());
        assertEquals(snapshot.aggregateZones("CUSTOM",List.of(code)),projected.group().orElseThrow());
        var group=projected.group().orElseThrow();
        assertEquals(snapshot.tickIndex(),group.tickIndex());
        assertTrue(RuntimeMetrics.aisle(null,List.of(cross),Optional.of(snapshot)).group().isEmpty());
        assertTrue(RuntimeMetrics.aisle(new HotAisleDefinition("none",List.of("WEST")),List.of(cross),Optional.of(snapshot)).group().isEmpty());
        assertTrue(RuntimeMetrics.aisle(aisle,List.of(cross),Optional.empty()).group().isEmpty());
        var actual=session.definition().layout().hotAisles();
        assertNotEquals(RuntimeMetrics.aisle(actual.getFirst(),session.coolingZones(),Optional.of(snapshot)).zones(),
                RuntimeMetrics.aisle(actual.getLast(),session.coolingZones(),Optional.of(snapshot)).zones());
    }
    @Test void summaryUsesSameSnapshotAndPausedChangesDoNotRewriteIt() throws Exception {
        for(boolean coupled:new boolean[]{true,false}) {
            var session=session(coupled,false);
            for (var unit:session.coolingUnits()) session.setCoolingEnabled(unit.code(),true);
            session.step();
            var before=session.snapshot();var s=before.operationalSnapshot();
            var text=overview(session);
            assertEquals(String.format(Locale.ROOT,"%.1f°C",s.averageOnlineServerTemperatureCelsius()), text.averageTemperature());
            assertEquals(String.format(Locale.ROOT, "%.1f°C", s.hottestRackAverageTemperatureCelsius()),
                    text.maximumRackTemperature());
            assertEquals(String.format(Locale.ROOT, "%.0f%%", s.totalItUtilization() * 100), text.itLoad());
            var hottest = s.hottestRackLocation().orElseThrow();
            assertEquals(hottest.column() + "-" + hottest.rackCode().value(), text.maximumRackLocation());
            s.facilityEnergySnapshot().ifPresent(f -> { assertEquals(f.coolingPowerWatts(),s.coolingPowerWatts()); assertEquals(f.totalFacilityPowerWatts(),s.totalFacilityPowerWatts()); });
            var aisle=session.definition().layout().hotAisles().getFirst();
            var group=RuntimeMetrics.aisle(aisle,session.coolingZones(),before.coolingSnapshot());
            for (var unit:session.coolingUnits()) session.setCoolingEnabled(unit.code(),false);
            assertSame(before,session.snapshot());assertEquals(text, overview(session));
            assertEquals(group,RuntimeMetrics.aisle(aisle,session.coolingZones(),session.snapshot().coolingSnapshot()));
            session.step();assertEquals(before.tickIndex()+1,session.snapshot().tickIndex());
            var next=RuntimeMetrics.aisle(aisle,session.coolingZones(),session.snapshot().coolingSnapshot()).group().orElseThrow();
            assertEquals(session.snapshot().coolingSnapshot().orElseThrow().tickIndex(),next.tickIndex());
            assertTrue(group.group().orElseThrow().supplyAirflowCubicMetersPerSecond()>0);
            assertEquals(0.0,next.supplyAirflowCubicMetersPerSecond());
            assertEquals(0.0,next.exhaustAirflowCubicMetersPerSecond());
        }
    }
    @Test void missingOnlineMetricsAndPueUseClassicPresentation() throws Exception {
        var session = session(false, true);
        var values = overview(session);
        assertEquals("--", values.averageTemperature());
        assertEquals("--", values.maximumRackTemperature());
        assertEquals("--", values.maximumRackLocation());
        assertEquals("0%", values.itLoad());
        assertEquals("--", values.pue());
        assertEquals(0, values.pueSegments());
        assertEquals("IDLE", values.systemStatus());
    }

    @Test void hvacCardAndCurveUseTheSameRecordedGlobalValueAcrossPauseAndAdvance() throws Exception {
        var session = session(true, false);
        for (var unit : session.coolingUnits()) session.setCoolingEnabled(unit.code(), true);
        var rackUnits = session.snapshot().rackCoolingSnapshot().orElseThrow().units();
        for (var unit : rackUnits) session.setRackCooling(unit.rackLocation(), true);
        session.step();

        var step = session.snapshot();
        var room = step.coolingSnapshot().orElseThrow();
        var group = room.aggregateZones("ROOM", room.zones().stream().map(zone -> zone.zoneCode()).toList());
        assertTrue(step.rackCoolingSnapshot().orElseThrow().totalActualCoolingPowerWatts() > 0);
        double fraction = step.globalCoolingCapacityUtilization().orElseThrow();
        assertTrue(Math.abs(group.coolingLoad() - fraction) > 1e-6, "fixture distinguishes room-only from global HVAC");

        var chart = new HvacChart();
        var before = session.recentHistory(10);
        assertSame(step, before.getLast());
        var curve = chart.draw(before);
        assertEquals(chart.y(fraction), curve.getLast().y(), 1e-4f);
        var values = overview(session);
        assertEquals(String.format(Locale.ROOT, "%.0f%%", fraction * 100), values.hvacLoad());
        assertEquals(String.format(Locale.ROOT, "%.2f", step.operationalSnapshot().pue()), values.pue());
        assertTrue(values.pueSegments() > 0);

        for (var unit : session.coolingUnits()) session.setCoolingEnabled(unit.code(), false);
        for (var unit : rackUnits) session.setRackCooling(unit.rackLocation(), false);
        assertSame(step, session.snapshot());
        assertEquals(values.hvacLoad(), overview(session).hvacLoad());
        assertEquals(curve, chart.draw(session.recentHistory(10)));

        session.step();
        var advanced = session.recentHistory(10);
        assertSame(step, advanced.get(advanced.size() - 2));
        assertSame(session.snapshot(), advanced.getLast());
        assertEquals(step.tickIndex() + 1, advanced.getLast().tickIndex());
        assertEquals(0.0, advanced.getLast().globalCoolingCapacityUtilization().orElseThrow());
        assertEquals("0%", overview(session).hvacLoad());
        var segment = chart.draw(advanced).getLast();
        assertEquals(chart.y(0), segment.y(), 1e-4f);
        assertEquals(chart.y(fraction), segment.previousY(), 1e-4f);
    }

    @Test void absentHvacValueLeavesItsTickPositionAndBreaksTheCurve() throws Exception {
        var session = session(false, false);
        for (int i = 0; i < 4; i++) session.step();
        var steps = new ArrayList<>(session.recentHistory(5));
        var middle = steps.get(2);
        double missing = Double.NaN;
        var noCooling = new DatacenterOperationalSnapshot(middle.tickIndex(), middle.elapsedSeconds(),
                Map.of(), Map.of(), 20, Optional.empty(), missing, missing, 0, 0, 0, missing, missing, missing);
        var absent = new DatacenterSimulationStepSnapshot(middle.energySnapshot(), middle.temperatureSnapshot(),
                middle.healthSnapshot(), Optional.empty(), noCooling);
        steps.set(2, absent);
        assertTrue(absent.globalCoolingCapacityUtilization().isEmpty());
        assertEquals("--", GlobalOverviewPresentation.project(noCooling, absent.healthSnapshot(),
                session.definition().alertPolicy(), session.overviewFormats()).hvacLoad());

        var chart = new HvacChart();
        var segments = chart.draw(steps);
        assertEquals(2, segments.size());
        assertEquals(chart.left + 1, segments.getFirst().x(), 1e-4f);
        assertEquals(chart.left, segments.getFirst().previousX(), 1e-4f);
        assertEquals(chart.left + 4, segments.getLast().x(), 1e-4f);
        assertEquals(chart.left + 3, segments.getLast().previousX(), 1e-4f);
    }

    private GlobalOverviewPresentation.Values overview(RuntimeSession session) {
        var step = session.snapshot();
        return GlobalOverviewPresentation.project(step.operationalSnapshot(), step.healthSnapshot(),
                session.definition().alertPolicy(), session.overviewFormats());
    }

    private record Segment(float x, float y, float previousX, float previousY) { }

    private static final class HvacChart extends PApplet {
        private final Properties config = new Properties();
        private final List<Segment> segments = new ArrayList<>();
        private final float left;
        private final float right;
        private final float top;
        private final float bottom;

        HvacChart() throws Exception {
            width = 1920;
            height = 1014;
            try (var reader = Files.newBufferedReader(Path.of("data/config.properties"))) {
                config.load(reader);
            }
            left = measure("min.x", width);
            right = measure("max.x", width);
            top = measure("min.y", height);
            bottom = measure("max.y", height);
        }

        private float measure(String axis, int size) {
            return Float.parseFloat(config.getProperty("ui.hvac.load." + axis)) * size;
        }

        float y(double fraction) {
            return (float) (bottom - fraction * (bottom - top));
        }

        List<Segment> draw(List<DatacenterSimulationStepSnapshot> steps) {
            var previous = new Properties();
            previous.putAll(Launcher.PROPS);
            try {
                Launcher.PROPS.putAll(config);
                segments.clear();
                new OverviewCardGraphs(this, count -> steps.subList(Math.max(0, steps.size() - count), steps.size())).draw();
                return List.copyOf(segments);
            } finally {
                Launcher.PROPS.clear();
                Launcher.PROPS.putAll(previous);
            }
        }

        @Override public void pushStyle() { }
        @Override public void popStyle() { }
        @Override public void strokeWeight(float weight) { }
        @Override public void stroke(int color) { }
        @Override public void line(float x, float y, float previousX, float previousY) {
            if (x >= left && x <= right) segments.add(new Segment(x, y, previousX, previousY));
        }
    }

    @Test void formerCoolingButtonPositionKeepsIntegratedRackSelection() throws Exception {
        var session = session(true, false);
        var room = new RoomMap(session.definition().layout());
        var sketch = new RuntimeTestApplet(1920, 1011);
        var layout = new RuntimeLayout(sketch.width, sketch.height);
        var props = new Properties();
        try (var in = Files.newInputStream(Path.of("data/config.properties"))) {
            props.load(in);
        }
        try (var view = new RuntimeView(sketch, layout, null, room, session, new RuntimeClock(props, () -> 0))) {
            var target = new RackLocation("C02", "R01");
            var point = room.geometry(layout, sketch.width, sketch.height).racks().stream()
                    .filter(p -> p.rack().location().equals(target)).findFirst().orElseThrow().bounds()
                    .resolve(sketch.width, sketch.height);
            click(view, point.x(), point.y());
            assertEquals(target, room.selected());

            var before = session.snapshot();
            var panel = layout.resolve(RuntimeLayout.Area.SELECTED_AISLE, sketch.width, sketch.height);
            // The left side of the former Cooling control, outside the configured navigation.
            click(view, panel.x() + panel.width() * (2275 - 1722) / 949,
                    panel.y() + panel.height() * (195 - 154) / 1095);
            assertEquals(target, room.selected());

            var selection = new AisleSelection(room);
            selection.selectRack(target);
            var rack = selection.perspective(layout, sketch.width, sketch.height).racks().stream()
                    .filter(p -> p.location().equals(new RackLocation("C03", "R01"))).findFirst().orElseThrow();
            var face = rack.top().center();
            click(view, face.x(), face.y());
            assertEquals(rack.location(), room.selected());
            assertSame(before, session.snapshot());
        }
    }

    private void click(RuntimeView view,float x,float y) {
        for(int action:new int[]{processing.event.MouseEvent.PRESS,processing.event.MouseEvent.RELEASE})
            view.mouseEvent(new processing.event.MouseEvent(this,0,action,0,(int)x,(int)y,1,1));
    }
}
