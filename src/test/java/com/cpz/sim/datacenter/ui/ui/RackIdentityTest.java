package com.cpz.sim.datacenter.ui.ui;

import com.cpz.sim.datacenter.config.json.JsonDatacenterConfigLoader;
import com.cpz.sim.datacenter.model.Rack;
import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.sim.datacenter.model.ServerLocation;
import com.cpz.sim.datacenter.model.ThermalProtectionState;
import com.cpz.sim.datacenter.snapshot.RackOperationalSnapshot;
import com.cpz.sim.datacenter.ui.runtime.RoomMap;
import com.cpz.sim.datacenter.ui.runtime.RuntimeSession;
import com.cpz.sim.datacenter.ui.simulation.SimulationContainer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A rack is identified by its column plus its code, never by the code alone.
 *
 * <p>The shipped room reuses R01..R12 in all eight columns, so any index keyed by the bare rack
 * code keeps one rack per code and silently drops the rest. These tests start the real CLASSIC
 * graph and the RUNTIME session over both rack definition orders and check that every physical
 * position survives and reports its own data, including a code that exists in a single column.</p>
 *
 * @author CPZ
 */
class RackIdentityTest {

    /** Same code as {@link #SECOND}, different column. */
    private static final RackLocation FIRST = new RackLocation("C01", "R01");
    private static final RackLocation SECOND = new RackLocation("C02", "R01");
    /** Code renamed by the fixture so that it exists in one column only. */
    private static final RackLocation UNIQUE = new RackLocation("C08", "RZ9");
    private static final RackLocation RENAMED_SOURCE = new RackLocation("C08", "R01");
    private static final List<String> SECOND_OFFLINE_SLOTS = List.of("S01", "S02", "S03");
    private static final List<String> UNIQUE_OFFLINE_SLOTS = List.of("S01");
    private static final String SHUTDOWN_SLOT = "S10";
    private static final int ROOM_RACKS = 96;
    private static final int ROOM_RACK_CODES = 13;
    private static final int REPEATED_CODE_RACKS = 7;
    private static final int INSTALLED_SERVERS = 10;
    private static final int RACK_SLOTS = 12;

    @TempDir Path directory;

    @ParameterizedTest(name = "reversed rack definition order = {0}")
    @ValueSource(booleans = {false, true})
    void classicStartupKeepsEveryRackPositionAndReadsItsOwnData(boolean reversed) throws IOException {
        var simulation = new SimulationContainer();
        ClassicSimulationFixture.start(simulation, configuration(reversed), properties());
        var datacenter = simulation.datacenter();

        // Every defined position survives; an index keyed by the bare code would keep 13 of 96.
        assertEquals(ROOM_RACKS, datacenter.getRacks().size());
        assertEquals(ROOM_RACKS, datacenter.getRacks().stream().map(Rack::getLocation).distinct().count());
        assertEquals(ROOM_RACK_CODES, datacenter.getRacks().stream().map(rack -> rack.getCode().value()).distinct().count());
        assertEquals(REPEATED_CODE_RACKS, datacenter.getRacks().stream()
                .filter(rack -> FIRST.rackCode().equals(rack.getCode())).count());

        // The selected-rack path resolves the complete location, so same-code racks stay apart.
        assertEquals(FIRST, datacenter.findRack(FIRST.column(), FIRST.rackCode().value()).orElseThrow().getLocation());
        assertEquals(SECOND, datacenter.findRack(SECOND.column(), SECOND.rackCode().value()).orElseThrow().getLocation());
        assertEquals(UNIQUE, datacenter.findRack(UNIQUE).orElseThrow().getLocation());
        assertTrue(datacenter.findRack(new RackLocation(FIRST.column(), UNIQUE.rackCode())).isEmpty());
        assertTrue(datacenter.findRack(RENAMED_SOURCE).isEmpty());

        var room = simulation.operationalSnapshot();
        assertEquals(ROOM_RACKS, room.racks().size());
        assertRack(room.getRack(FIRST), FIRST, INSTALLED_SERVERS);
        assertRack(room.getRack(SECOND), SECOND, INSTALLED_SERVERS - SECOND_OFFLINE_SLOTS.size());
        assertRack(room.getRack(UNIQUE), UNIQUE, INSTALLED_SERVERS - UNIQUE_OFFLINE_SLOTS.size());
        // The two R01 racks must not be interchangeable in anything the panels display.
        assertNotEquals(room.getRack(FIRST).onlineServerCount(), room.getRack(SECOND).onlineServerCount());
        assertNotEquals(room.getRack(FIRST).currentPowerWatts(), room.getRack(SECOND).currentPowerWatts());

        // Integrated rack cooling is installed on C01-R01 only, never on the other R01 racks.
        var cooling = simulation.thermalPipeline().rackCoolingSystem().orElseThrow();
        assertEquals("RACK-COOLING-C01-R01", cooling.findUnitForRack(FIRST).orElseThrow().code());
        assertTrue(cooling.findUnitForRack(SECOND).isEmpty());
        assertTrue(cooling.findUnitForRack(UNIQUE).isEmpty());
    }

    @ParameterizedTest(name = "reversed rack definition order = {0}")
    @ValueSource(booleans = {false, true})
    void classicRackHealthMarksOnlyTheAffectedPosition(boolean reversed) throws IOException {
        var simulation = new SimulationContainer();
        var manager = ClassicSimulationFixture.start(simulation, configuration(reversed), properties());
        var server = simulation.datacenter()
                .getServer(new ServerLocation(SECOND.column(), SECOND.rackCode(), SHUTDOWN_SLOT)).orElseThrow();
        simulation.temperatureSystem().setTemperatureCelsius(server.getCode(), 110);
        simulation.engine().step();
        manager.updateSnapshots();

        assertEquals(ThermalProtectionState.SHUTDOWN, server.getThermalProtectionState());
        // RoomPanelUpdater colours one Indicator per rack from this set, keyed by physical location.
        assertEquals(Set.of(SECOND), HealthPresentation.criticalRacks(simulation.healthSnapshot()));
    }

    @ParameterizedTest(name = "reversed rack definition order = {0}")
    @ValueSource(booleans = {false, true})
    void runtimeResolvesTheSamePositionsAsClassic(boolean reversed) throws IOException {
        var definition = new JsonDatacenterConfigLoader().load(configuration(reversed));
        var room = new RoomMap(definition.layout());
        assertEquals(ROOM_RACKS, room.racks().size());
        assertEquals(ROOM_RACKS, room.racks().stream().map(RoomMap.Rack::location).distinct().count());
        for (var location : List.of(FIRST, SECOND, UNIQUE)) {
            var matches = room.racks().stream().filter(rack -> rack.location().equals(location)).toList();
            assertEquals(1, matches.size(), location.code());
            assertEquals(RACK_SLOTS, matches.getFirst().slots().size(), location.code());
            room.select(location);
            assertEquals(location, room.selected(), location.code());
        }

        var operational = new RuntimeSession(definition, properties()).snapshot().operationalSnapshot();
        assertRack(operational.getRack(FIRST), FIRST, INSTALLED_SERVERS);
        assertRack(operational.getRack(SECOND), SECOND, INSTALLED_SERVERS - SECOND_OFFLINE_SLOTS.size());
        assertRack(operational.getRack(UNIQUE), UNIQUE, INSTALLED_SERVERS - UNIQUE_OFFLINE_SLOTS.size());
        assertNotEquals(operational.getRack(FIRST).currentPowerWatts(),
                operational.getRack(SECOND).currentPowerWatts());
    }

    private static void assertRack(RackOperationalSnapshot rack, RackLocation location, int online) {
        assertEquals(location, rack.location(), location.code());
        assertEquals(INSTALLED_SERVERS, rack.installedServerCount(), location.code());
        assertEquals(online, rack.onlineServerCount(), location.code());
    }

    /**
     * Writes a room where R01 is repeated across columns, one rack carries a code used by a single
     * column, and the three racks under test hold distinguishable server data.
     *
     * @param reversed whether rack and server definitions are written in reverse order
     * @return path of the generated datacenter configuration
     */
    private Path configuration(boolean reversed) throws IOException {
        var mapper = new ObjectMapper();
        var root = (ObjectNode) mapper.readTree(Path.of("data/config/datacenter.json").toFile());
        rename(root, RENAMED_SOURCE, UNIQUE);
        takeOffline(root, SECOND, SECOND_OFFLINE_SLOTS);
        takeOffline(root, UNIQUE, UNIQUE_OFFLINE_SLOTS);
        if (reversed) {
            reverse((ArrayNode) root.get("layout").get("racks"));
            reverse((ArrayNode) root.get("servers"));
        }
        Path path = directory.resolve("rack-identity-" + (reversed ? "reversed" : "declared") + ".json");
        mapper.writeValue(path.toFile(), root);
        return path;
    }

    /** Renames one rack code in the layout, its servers, and the cooling zone that lists it. */
    private static void rename(ObjectNode root, RackLocation source, RackLocation target) {
        String column = source.column();
        String previous = source.rackCode().value();
        String code = target.rackCode().value();
        for (JsonNode rack : root.get("layout").get("racks"))
            if (column.equals(rack.get("column").asText()) && previous.equals(rack.get("code").asText()))
                ((ObjectNode) rack).put("code", code);
        for (JsonNode server : root.get("servers"))
            if (column.equals(server.get("column").asText()) && previous.equals(server.get("rackCode").asText()))
                ((ObjectNode) server).put("rackCode", code);
        for (JsonNode zone : root.get("cooling").get("zones")) {
            boolean sameColumn = false;
            for (JsonNode value : zone.get("columns")) sameColumn |= column.equals(value.asText());
            if (!sameColumn) continue;
            var codes = (ArrayNode) zone.get("rackCodes");
            for (int index = 0; index < codes.size(); index++)
                if (previous.equals(codes.get(index).asText())) codes.set(index, TextNode.valueOf(code));
        }
    }

    private static void takeOffline(ObjectNode root, RackLocation rack, List<String> slots) {
        for (JsonNode server : root.get("servers")) {
            if (!rack.column().equals(server.get("column").asText())
                    || !rack.rackCode().value().equals(server.get("rackCode").asText())) continue;
            if (slots.contains(server.get("slot").asText())) ((ObjectNode) server).put("status", "OFFLINE");
        }
    }

    private static void reverse(ArrayNode array) {
        var items = new ArrayList<JsonNode>();
        array.forEach(items::add);
        Collections.reverse(items);
        array.removeAll();
        items.forEach(array::add);
    }

    private static Properties properties() throws IOException {
        var properties = new Properties();
        try (var reader = Files.newBufferedReader(Path.of("data/config.properties"))) {
            properties.load(reader);
        }
        return properties;
    }
}
