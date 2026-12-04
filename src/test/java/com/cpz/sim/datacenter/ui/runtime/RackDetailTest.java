package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.sim.datacenter.health.ServerAlertReason;
import com.cpz.sim.datacenter.history.DatacenterSimulationStepSnapshot;
import com.cpz.sim.datacenter.model.*;
import com.cpz.sim.datacenter.snapshot.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RackDetailTest {
    @TempDir Path tempDir;
    private RuntimeSession session() throws Exception {
        var props = new Properties(); try (var in = Files.newInputStream(Path.of("data/config.properties"))) { props.load(in); }
        return new RuntimeSession(RoomMap.loadDefinition(), props);
    }
    @Test void joinsFullLocationsRegardlessOfSnapshotOrderAndKeepsRealSlots() throws Exception {
        var session = session(); var room = RoomMap.load(); var snap = session.snapshot();
        var a = room.racks().stream().filter(r -> r.location().equals(new RackLocation("C01", "R01"))).findFirst().orElseThrow();
        var b = room.racks().stream().filter(r -> r.location().equals(new RackLocation("C02", "R01"))).findFirst().orElseThrow();
        var energies = new ArrayList<>(snap.energySnapshot().servers()); Collections.reverse(energies);
        var temperatures = new ArrayList<>(snap.temperatureSnapshot().servers()); Collections.rotate(temperatures, 4);
        var health = new ArrayList<>(snap.healthSnapshot().servers()); Collections.reverse(health);
        var reordered = copy(snap, energies, temperatures, health);
        var first = RackDetail.project(a, session.serverRoles(), reordered);
        var second = RackDetail.project(b, session.serverRoles(), reordered);
        assertEquals(a.slots(), first.rows().stream().map(r -> r.location().slot()).toList());
        assertEquals(snap.operationalSnapshot().getRack(a.location()), first.summary());
        for (var row : first.rows()) if (row.installed()) {
            assertEquals(row.location(), row.energy().location()); assertEquals(row.location(), row.temperature().location()); assertEquals(row.location(), row.health().location());
            assertEquals(session.serverRoles().get(row.location()), row.role());
        }
        assertTrue(first.rows().stream().allMatch(r -> r.location().column().equals("C01")));
        assertTrue(second.rows().stream().allMatch(r -> r.location().column().equals("C02")));
        assertTrue(first.rows().stream().anyMatch(r -> !r.installed()));
        session.step(); assertEquals(session.snapshot().operationalSnapshot().getRack(a.location()), RackDetail.project(a, session.serverRoles(), session.snapshot()).summary());
    }
    private DatacenterSimulationStepSnapshot copy(DatacenterSimulationStepSnapshot snap, List<ServerEnergySnapshot> e, List<ServerTemperatureSnapshot> t, List<ServerHealthSnapshot> h) {
        var original = snap.energySnapshot();
        return new DatacenterSimulationStepSnapshot(new EnergyConsumptionSnapshot(original.tickIndex(), original.elapsedSeconds(), original.totalItPowerWatts(), original.consumedEnergyWh(), e),
                new TemperatureSnapshot(snap.tickIndex(), snap.elapsedSeconds(), snap.temperatureSnapshot().ambientTemperatureCelsius(), t),
                new HealthSnapshot(snap.tickIndex(), snap.elapsedSeconds(), h), snap.coolingSnapshot(), snap.operationalSnapshot(), snap.coupledThermalSnapshot());
    }
    @Test void distinguishesMissingHealthAlertAndOfflineFromEmpty() throws Exception {
        var session = session(); var snap = session.snapshot(); var location = new ServerLocation("C01", "R01", "S01");
        var rack = RoomMap.load().racks().stream().filter(r -> r.location().equals(location.rackLocation())).findFirst().orElseThrow();
        var h = new ArrayList<>(snap.healthSnapshot().servers());
        var old = h.stream().filter(s -> s.location().equals(location)).findFirst().orElseThrow(); h.remove(old);
        var missing = RackDetail.project(rack, session.serverRoles(), copy(snap, snap.energySnapshot().servers(), snap.temperatureSnapshot().servers(), h)).rows().getFirst();
        assertTrue(missing.installed()); assertTrue(missing.incomplete()); assertNull(missing.health());
        h.add(new ServerHealthSnapshot(old.serverCode(), old.column(), old.rackCode(), old.slot(), HardwareStatus.ALERT,
                Set.of(ServerAlertReason.HIGH_UTILIZATION, ServerAlertReason.HIGH_TEMPERATURE), old.utilization(), old.temperatureCelsius()));
        var alert = RackDetail.project(rack, session.serverRoles(), copy(snap, snap.energySnapshot().servers(), snap.temperatureSnapshot().servers(), h)).rows().getFirst();
        assertTrue(alert.health().hasAlertReason(ServerAlertReason.HIGH_TEMPERATURE)); assertTrue(alert.health().hasAlertReason(ServerAlertReason.HIGH_UTILIZATION));
        h.remove(h.size()-1); h.add(new ServerHealthSnapshot(old.serverCode(), old.column(), old.rackCode(), old.slot(), HardwareStatus.OFFLINE, Set.of(), old.utilization(), old.temperatureCelsius()));
        var offline = RackDetail.project(rack, session.serverRoles(), copy(snap, snap.energySnapshot().servers(), snap.temperatureSnapshot().servers(), h)).rows().getFirst();
        assertEquals(HardwareStatus.OFFLINE, offline.health().status()); assertNotNull(offline.energy()); assertNotNull(offline.temperature());
        assertEquals(RackDisplay.OFFLINE, RackPanel.indicatorColor(offline, session.range()));
        var empty = new RackDetail.Row(new ServerLocation("C01", "R01", "S07"), null, null, null, null);
        assertEquals(com.cpz.sim.datacenter.ui.util.Constants.COLOR_EMPTY_RACK, RackPanel.indicatorColor(empty, session.range()));
        var noTemperature = new RackDetail.Row(location, ServerRole.GENERAL_PURPOSE, null, missing.energy(), missing.health());
        assertEquals(RackDisplay.UNAVAILABLE, RackPanel.indicatorColor(noTemperature, session.range()));
        var t = alert.temperature();
        var cool = new ServerTemperatureSnapshot(t.serverCode(), t.column(), t.rackCode(), t.slot(), t.status(), t.utilization(), t.currentPowerWatts(), 20);
        var hot = new ServerTemperatureSnapshot(t.serverCode(), t.column(), t.rackCode(), t.slot(), t.status(), t.utilization(), t.currentPowerWatts(), 80);
        var range = new com.cpz.sim.datacenter.ui.simulation.TemperatureRange(20, 80);
        assertNotEquals(RackPanel.indicatorColor(new RackDetail.Row(location, alert.role(), cool, alert.energy(), alert.health()), range),
                RackPanel.indicatorColor(new RackDetail.Row(location, alert.role(), hot, alert.energy(), alert.health()), range));
    }
    @Test void rackFrameAlignsWithAisleAndSlotBandsFitDifferentCapacities() {
        for (int[] size : new int[][]{{1920, 1080}, {1920, 1011}, {800, 800}}) {
            var layout = new RuntimeLayout(size[0], size[1]);
            var rack = layout.resolve(RuntimeLayout.Area.SELECTED_RACK, size[0], size[1]);
            var aisle = layout.resolve(RuntimeLayout.Area.SELECTED_AISLE, size[0], size[1]);
            assertEquals(aisle.y(), rack.y(), .001f);
            assertEquals(aisle.height(), rack.height(), .001f);
            assertTrue(rack.x() >= aisle.x() + aisle.width());
            assertTrue(rack.x() + rack.width() <= size[0]);
        }
        assertEquals(161, RackPanel.rowBand(0, 12).top(), .01f);
        assertEquals(65.026f, RackPanel.rowBand(1, 12).top() - RackPanel.rowBand(0, 12).top(), .01f);
        for (int count : new int[]{1, 3, 12, 24}) {
            float end = 161;
            for (int i = 0; i < count; i++) {
                var band = RackPanel.rowBand(i, count);
                assertTrue(band.top() >= end);
                assertTrue(band.height() > 0);
                end = band.top() + band.height();
            }
            assertEquals(936, end, .01f);
        }
    }
    @Test void provenanceReportsSimulatedInputsAndGranularity() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        for (String mode : List.of("UTILIZATION_DRIVEN", "POWER_DRIVEN", "TEMPERATURE_DRIVEN")) {
            var root = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(Path.of("data/config/datacenter.json").toFile());
            root.put("dataInputMode", mode);
            if (mode.equals("POWER_DRIVEN")) root.put("powerInputGranularity", "RACK");
            if (mode.equals("TEMPERATURE_DRIVEN")) { root.remove("rackCooling"); root.remove("roomAirTemperature"); root.put("temperatureInputGranularity", "AISLE"); }
            var path = tempDir.resolve(mode + ".json"); mapper.writeValue(path.toFile(), root);
            var definition = new com.cpz.sim.datacenter.config.json.JsonDatacenterConfigLoader().load(path);
            String legend = RackDetail.provenance(definition);
            assertTrue(legend.contains("Simulated input:"));
            if (mode.equals("POWER_DRIVEN")) assertTrue(legend.contains("W/server inferred"));
            if (mode.equals("TEMPERATURE_DRIVEN")) assertTrue(legend.contains("AISLE") && legend.contains("Temp assigned"));
        }
    }
    @Test void backendAcceptsDifferentSlotCountOrderAndNonConsecutiveCodes() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var root = (com.fasterxml.jackson.databind.node.ObjectNode) mapper.readTree(Path.of("data/config/datacenter.json").toFile());
        var layout = (com.fasterxml.jackson.databind.node.ObjectNode) root.get("layout");
        for (var node : layout.withArray("racks")) {
            if (node.path("column").asText().equals("C01") && node.path("code").asText().equals("R01")) {
                var slots = mapper.createArrayNode(); slots.add("S02"); slots.add("S01"); slots.add("EMPTY-X");
                ((com.fasterxml.jackson.databind.node.ObjectNode) node).set("slots", slots);
            }
        }
        var retained = mapper.createArrayNode();
        for (var server : root.withArray("servers")) {
            boolean rack = server.path("column").asText().equals("C01") && server.path("rackCode").asText().equals("R01");
            if (server.path("column").asText().equals("C02") && server.path("rackCode").asText().equals("R01") && server.path("slot").asText().equals("S01")) {
                ((com.fasterxml.jackson.databind.node.ObjectNode) server).put("role", "AI").put("workloadFactor", .1);
            }
            if (!rack || Set.of("S01", "S02").contains(server.path("slot").asText())) retained.add(server);
        }
        root.set("servers", retained);
        var path = tempDir.resolve("variant.json"); mapper.writeValue(path.toFile(), root);
        var definition = new com.cpz.sim.datacenter.config.json.JsonDatacenterConfigLoader().load(path);
        var props = new Properties(); try (var in = Files.newInputStream(Path.of("data/config.properties"))) { props.load(in); }
        var session = new RuntimeSession(definition, props); var room = new RoomMap(definition.layout());
        var a = room.racks().stream().filter(r -> r.location().equals(new RackLocation("C01", "R01"))).findFirst().orElseThrow();
        var b = room.racks().stream().filter(r -> r.location().equals(new RackLocation("C02", "R01"))).findFirst().orElseThrow();
        var first = RackDetail.project(a, session.serverRoles(), session.snapshot());
        assertEquals(List.of("S02", "S01", "EMPTY-X"), first.rows().stream().map(r -> r.location().slot()).toList());
        assertFalse(first.rows().getLast().installed());
        var second = RackDetail.project(b, session.serverRoles(), session.snapshot());
        assertEquals(12, second.rows().size());
        var c01 = first.rows().stream().filter(row -> row.location().slot().equals("S01")).findFirst().orElseThrow();
        var c02 = second.rows().stream().filter(row -> row.location().slot().equals("S01")).findFirst().orElseThrow();
        assertEquals(ServerRole.GENERAL_PURPOSE, c01.role()); assertEquals(ServerRole.AI, c02.role());
        assertNotEquals(c01.energy().utilization(), c02.energy().utilization());
    }
}
