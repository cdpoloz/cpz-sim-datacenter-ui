package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.sim.datacenter.config.json.JsonDatacenterConfigLoader;
import com.cpz.sim.datacenter.history.DatacenterSimulationStepSnapshot;
import com.cpz.sim.datacenter.model.HardwareStatus;
import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.sim.datacenter.snapshot.ServerTemperatureSnapshot;
import com.cpz.sim.datacenter.snapshot.TemperatureSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import processing.core.PApplet;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

class TrendDataTest {
    @TempDir Path tmp;

    private RuntimeSession session(Path config) throws Exception {
        var props = new Properties();
        try (var reader = Files.newBufferedReader(Path.of("data/config.properties"))) { props.load(reader); }
        return new RuntimeSession(new JsonDatacenterConfigLoader().load(config), props);
    }

    private RuntimeSession session() throws Exception {
        return session(Path.of("data/config/datacenter.json"));
    }

    @Test void allFiveSeriesUseRecordedFieldsAndStayStableDuringPause() throws Exception {
        var session = session();
        var rack = new RackLocation("C01", "R01");
        var before = session.snapshot();
        var server = TrendData.hottestServer(before, rack);
        assertNotNull(server);
        var original = TrendData.project(session.recentHistory(120), server);
        assertEquals(1, original.size());
        var coolingRack = before.rackCoolingSnapshot().orElseThrow().units().getFirst().rackLocation();
        session.setRackCooling(coolingRack, true);
        assertSame(before, session.snapshot());
        assertEquals(original, TrendData.project(session.recentHistory(120), server));

        session.step();
        var history = session.recentHistory(120);
        var samples = TrendData.project(history, server);
        assertEquals(2, samples.size());
        assertEquals(original.getFirst(), samples.getFirst());
        var step = history.getLast();
        var snapshot = step.operationalSnapshot();
        var current = samples.getLast();
        assertEquals(before.tickIndex() + 1, current.tick());
        assertEquals(session.snapshot().tickIndex(), current.tick());
        assertEquals(step.temperatureSnapshot().servers().stream().filter(row -> row.location().equals(server))
                .findFirst().orElseThrow().temperatureCelsius(), current.server());
        assertEquals(snapshot.averageOnlineServerTemperatureCelsius(), current.average());
        assertEquals(snapshot.roomAirTemperatureCelsius(), current.air());
        assertEquals(snapshot.currentItPowerWatts(), current.itWatts());
        assertEquals(snapshot.totalFacilityPowerWatts(), current.facilityWatts());
        assertTrue(current.facilityWatts() > current.itWatts());
    }

    @Test void historyKeepsOneServerIdentityAcrossChangesInRackMaximumAndMissingSamples() throws Exception {
        var session = session();
        var rack = new RackLocation("C01", "R01");
        var otherRack = new RackLocation("C02", "R01");
        var early = withServers(session.snapshot(), server(rack, "S01", 60), server(rack, "S02", 30), server(otherRack, "S01", 80));
        session.step();
        var gap = withServers(session.snapshot(), server(rack, "S01", 55), server(otherRack, "S01", 81));
        session.step();
        var last = withServers(session.snapshot(), server(rack, "S01", 35), server(rack, "S02", 52), server(otherRack, "S01", 82));
        var history = List.of(early, gap, last);
        var selected = TrendData.hottestServer(last, rack);
        assertEquals("S02", selected.slot());
        var samples = TrendData.project(history, selected);
        assertEquals(30, samples.getFirst().server());
        assertTrue(Double.isNaN(samples.get(1).server()));
        assertEquals(gap.tickIndex(), samples.get(1).tick());
        assertEquals(52, samples.getLast().server());
        var other = TrendData.project(history, TrendData.hottestServer(last, otherRack));
        assertEquals(List.of(80.0, 81.0, 82.0), other.stream().map(TrendData.Sample::server).toList());
        assertEquals(samples.getLast().average(), other.getLast().average());
        assertNull(TrendData.hottestServer(last, new RackLocation("C01", "R99")));
        assertTrue(TrendData.project(history, null).stream().allMatch(value -> Double.isNaN(value.server())));
        assertTrue(TrendData.project(List.of(), selected).isEmpty());
    }

    @Test void offlineServerTemperatureSurvivesWhileUnavailableMeansAndAirRemainGaps() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var root = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(Path.of("data/config/datacenter.json").toFile());
        root.remove("roomAirTemperature");
        root.remove("rackCooling");
        for (var server : root.withArray("servers")) ((com.fasterxml.jackson.databind.node.ObjectNode) server).put("status", "OFFLINE");
        var path = tmp.resolve("offline.json");
        mapper.writeValue(path.toFile(), root);
        var step = session(path).snapshot();
        var selected = TrendData.hottestServer(step, new RackLocation("C01", "R01"));
        assertNotNull(selected);
        var sample = TrendData.sample(step, selected);
        assertTrue(Double.isFinite(sample.server()));
        assertTrue(Double.isNaN(sample.average()));
        assertTrue(Double.isNaN(sample.air()));
    }

    @Test void plotBreaksAtMissingValuesAndUnrecordedTicks() {
        record Line(float from, float to) { }
        var lines = new ArrayList<Line>();
        var sketch = new PApplet() {
            @Override public void stroke(int color) { }
            @Override public void line(float x1, float y1, float x2, float y2) {
                lines.add(new Line(x2, x1));
            }
        };
        var samples = List.of(power(10, 100), power(11, 120), power(12, Double.NaN), power(13, 110),
                power(14, 130), power(16, 160));
        var plot = new TrendsPanel.Plot(0, 0, 100, 20);
        TrendsPanel.drawSeries(sketch, samples, plot, TrendData.Sample::facilityWatts, 0, 200, 0);
        assertEquals(List.of(new Line(0, 1), new Line(3, 4)), lines);
        lines.clear();
        TrendsPanel.drawSeries(sketch, samples.subList(0, 1), plot, TrendData.Sample::facilityWatts, 0, 200, 0);
        assertTrue(lines.isEmpty());
    }

    private static TrendData.Sample power(long tick, double facilityWatts) {
        return new TrendData.Sample(tick, Double.NaN, Double.NaN, Double.NaN, 90, facilityWatts);
    }

    @Test void aisleStripStillUsesItsSelectedGroupsOnlineMean() throws Exception {
        var session = session();
        session.step();
        var history = session.recentHistory(2);
        var aisles = session.definition().layout().hotAisles();
        for (var aisle : List.of(aisles.getFirst(), aisles.getLast())) {
            var projected = TrendData.aisle(history, aisle.code());
            for (int i = 0; i < history.size(); i++) {
                assertEquals(history.get(i).operationalSnapshot().getServerGroup(aisle.code()).averageOnlineTemperatureCelsius(),
                        projected.get(i).averageTemperature());
            }
        }
        assertTrue(TrendData.aisle(history, "missing").stream().allMatch(value -> Double.isNaN(value.averageTemperature())));
    }

    private static ServerTemperatureSnapshot server(RackLocation rack, String slot, double temperature) {
        return new ServerTemperatureSnapshot(slot, rack.column(), rack.rackCode(), slot,
                HardwareStatus.OFFLINE, 0, 0, temperature);
    }

    private static DatacenterSimulationStepSnapshot withServers(DatacenterSimulationStepSnapshot step,
                                                                 ServerTemperatureSnapshot... servers) {
        var temp = new TemperatureSnapshot(step.tickIndex(), step.elapsedSeconds(), step.temperatureSnapshot().ambientTemperatureCelsius(),
                List.of(servers));
        return new DatacenterSimulationStepSnapshot(step.energySnapshot(), temp, step.healthSnapshot(),
                step.coolingSnapshot(), step.operationalSnapshot(), step.coupledThermalSnapshot());
    }
}
