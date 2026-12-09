package com.cpz.sim.datacenter.ui.ui;

import com.cpz.sim.datacenter.config.json.JsonDatacenterConfigLoader;
import com.cpz.sim.datacenter.factory.DatacenterFactory;
import com.cpz.sim.datacenter.factory.PowerInputSourceFactory;
import com.cpz.sim.datacenter.input.NoiseRackPowerInputSource;
import com.cpz.sim.datacenter.input.NoiseServerPowerInputSource;
import com.cpz.sim.datacenter.input.PowerInputGranularity;
import com.cpz.sim.datacenter.model.HardwareStatus;
import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.sim.datacenter.model.ThermalProtectionState;
import com.cpz.sim.datacenter.snapshot.DatacenterOperationalSnapshot;
import com.cpz.sim.datacenter.snapshot.EnergyConsumptionSnapshot;
import com.cpz.sim.datacenter.snapshot.ServerEnergySnapshot;
import com.cpz.sim.datacenter.system.PowerInputSystem;
import com.cpz.sim.datacenter.ui.runtime.RuntimeSession;
import com.cpz.sim.datacenter.ui.simulation.SimulationContainer;
import com.cpz.sim.foundation.time.SimulationTick;
import com.cpz.utils.noise.FractalNoise;
import com.cpz.utils.noise.PerlinNoise;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;

import static com.cpz.sim.datacenter.input.PowerInputGranularity.RACK;
import static org.junit.jupiter.api.Assertions.*;

class PowerInputParityTest {
    private static final RackLocation RACK_WITH_SERVERS = new RackLocation("C01", "R01");
    private static final RackLocation EMPTY_RACK = new RackLocation("C01", "R05");
    private static final String SMALL = "S01";
    private static final String LARGE = "S02";
    private static final String OFFLINE = "S03";

    @TempDir Path directory;

    @ParameterizedTest
    @CsvSource({"SERVER,false", "SERVER,true", "RACK,false", "RACK,true"})
    void bothMapCompositionsPublishTheConfiguredPowerInput(PowerInputGranularity granularity, boolean coupled)
            throws IOException {
        Path path = configuration(granularity, coupled);
        var definition = new JsonDatacenterConfigLoader().load(path);
        var properties = properties();
        var classic = new SimulationContainer();
        var manager = ClassicSimulationFixture.start(classic, path, properties);
        var runtime = new RuntimeSession(definition, properties);

        var referenceDatacenter = new DatacenterFactory().create(definition);
        var referenceRack = new NoiseRackPowerInputSource(referenceDatacenter, legacyNoise(), .001);
        var referenceServer = new NoiseServerPowerInputSource(legacyNoise(), .001, .20, .85);
        for (int index = 1; index <= 3; index++) {
            if (index > 1) {
                classic.engine().step();
                manager.updateSnapshots();
                runtime.step();
            }
            var tick = tick(index);
            var energy = classic.energySnapshot();
            var room = classic.operationalSnapshot();
            var runtimeStep = runtime.snapshot();
            var runtimeRoom = runtimeStep.operationalSnapshot();
            String context = granularity + ", coupled=" + coupled + ", tick=" + index;
            assertEquals(index, energy.tickIndex(), context);
            assertEquals(index, runtimeStep.tickIndex(), context);
            for (String slot : List.of(SMALL, LARGE, OFFLINE)) {
                assertEquals(server(energy, slot), server(runtimeStep.energySnapshot(), slot), context + ", slot=" + slot);
            }
            assertEquals(room.getRack(RACK_WITH_SERVERS), runtimeRoom.getRack(RACK_WITH_SERVERS), context);

            if (granularity == RACK) {
                double rackWatts = referenceRack.currentPowerWatts(RACK_WITH_SERVERS, tick);
                // The two online slots have dynamic ranges of 200 W and 400 W.
                assertPower(energy, SMALL, rackWatts / 3, context);
                assertPower(energy, LARGE, rackWatts * 2 / 3, context);
                assertEquals(rackWatts, room.getRack(RACK_WITH_SERVERS).currentPowerWatts(), 1e-4, context);
            } else {
                for (var server : referenceDatacenter.getServers(RACK_WITH_SERVERS)) {
                    if (server.getStatus() != HardwareStatus.OFFLINE) {
                        assertPower(energy, server.getLocation().slot(), referenceServer.currentPowerWatts(server, tick), context);
                    }
                }
            }
            assertPower(energy, OFFLINE, 0, context);
            assertEmptyRack(room);
            assertEmptyRack(runtimeRoom);
        }
    }

    @Test
    void rackFactoryReadsOncePerTickForMultipleServers() throws IOException {
        var definition = new JsonDatacenterConfigLoader().load(configuration(RACK, false));
        var datacenter = new DatacenterFactory().create(definition);
        datacenter.getServers().stream()
                .filter(server -> !server.getLocation().rackLocation().equals(RACK_WITH_SERVERS))
                .forEach(server -> server.setStatus(HardwareStatus.OFFLINE));
        var reads = new AtomicInteger();
        var source = new PowerInputSourceFactory().create(definition, datacenter, position -> {
            reads.incrementAndGet();
            return 0.5f;
        }, .001, .20, .85);
        var power = new PowerInputSystem(datacenter, source);
        for (int index = 1; index <= 2; index++) {
            power.update(tick(index));
            assertEquals(index, reads.get());
            assertEquals(515, datacenter.getTotalItPowerWatts(), 1e-4);
        }
    }

    @Test
    void classicResetRecomputesTheFirstRackReadingAndPublishesStandbySeparately() throws IOException {
        Path path = configuration(RACK, false);
        var classic = new SimulationContainer();
        var manager = ClassicSimulationFixture.start(classic, path, properties());
        var first = classic.energySnapshot();
        var referenceDatacenter = new DatacenterFactory().create(classic.datacenterDefinition());
        var referenceRack = new NoiseRackPowerInputSource(referenceDatacenter, legacyNoise(), .001);
        assertPower(first, SMALL, referenceRack.currentPowerWatts(RACK_WITH_SERVERS, tick(1)) / 3, "first run");

        classic.engine().reset();
        classic.simulationHistoryRecorder().clear();
        var largeLocation = server(first, LARGE).location();
        var large = classic.datacenter().getServer(largeLocation).orElseThrow();
        classic.temperatureSystem().setTemperatureCelsius(large.getCode(), 110);
        referenceDatacenter.getServer(largeLocation).orElseThrow().setStatus(HardwareStatus.OFFLINE);

        manager.initializeInitialSimulationState();
        manager.updateSnapshots();
        var restarted = classic.energySnapshot();
        double rackWatts = referenceRack.currentPowerWatts(RACK_WITH_SERVERS, tick(1));
        assertEquals(first.tickIndex(), restarted.tickIndex());
        assertEquals(ThermalProtectionState.SHUTDOWN, large.getThermalProtectionState());
        assertPower(restarted, SMALL, rackWatts, "restarted run");
        assertNotEquals(server(first, SMALL).currentPowerWatts(), server(restarted, SMALL).currentPowerWatts());
        assertPower(restarted, LARGE, 5, "thermal standby");
        assertPower(restarted, OFFLINE, 0, "operator offline");
        assertEquals(rackWatts + 5, classic.operationalSnapshot().getRack(RACK_WITH_SERVERS).currentPowerWatts(), 1e-4);
    }

    private Path configuration(PowerInputGranularity granularity, boolean coupled) throws IOException {
        var mapper = new ObjectMapper();
        var root = (ObjectNode) mapper.readTree(Path.of("data/config/datacenter.json").toFile());
        root.put("dataInputMode", "POWER_DRIVEN");
        root.put("powerInputGranularity", granularity.name());
        if (!coupled) {
            root.remove("roomAirTemperature");
            root.remove("rackCooling");
        }
        var models = root.withArray("serverModels");
        var smallModel = (ObjectNode) models.valueStream()
                .filter(model -> "SRV-DEMO-001".equals(model.path("modelCode").asText())).findFirst().orElseThrow();
        models.add(smallModel.deepCopy().put("modelCode", "POWER-TEST-LARGE").put("maxPowerWatts", 500));
        for (var entry : root.withArray("servers")) {
            var server = (ObjectNode) entry;
            if (!RACK_WITH_SERVERS.column().equals(server.path("column").asText())
                    || !RACK_WITH_SERVERS.rackCode().value().equals(server.path("rackCode").asText())) continue;
            switch (server.path("slot").asText()) {
                case SMALL -> { }
                case LARGE -> server.put("modelCode", "POWER-TEST-LARGE");
                default -> server.put("status", "OFFLINE");
            }
        }
        Path path = directory.resolve("power-driven.json");
        mapper.writeValue(path.toFile(), root);
        return path;
    }

    private static Properties properties() throws IOException {
        var properties = new Properties();
        try (var reader = Files.newBufferedReader(Path.of("data/config.properties"))) {
            properties.load(reader);
        }
        return properties;
    }

    private static FractalNoise legacyNoise() {
        return new FractalNoise(new PerlinNoise(1234L), 5, 1.0f, 2.0f, 0.5f);
    }

    private static SimulationTick tick(int index) {
        return new SimulationTick(index, Duration.ofMinutes(index), Duration.ofMinutes(1));
    }

    private static ServerEnergySnapshot server(EnergyConsumptionSnapshot energy, String slot) {
        return energy.servers().stream()
                .filter(server -> server.location().rackLocation().equals(RACK_WITH_SERVERS) && server.slot().equals(slot))
                .findFirst().orElseThrow();
    }

    private static void assertPower(EnergyConsumptionSnapshot energy, String slot, double expected, String context) {
        assertEquals(expected, server(energy, slot).currentPowerWatts(), 1e-4, context + ", slot=" + slot);
    }

    private static void assertEmptyRack(DatacenterOperationalSnapshot room) {
        var empty = room.getRack(EMPTY_RACK);
        assertEquals(0, empty.installedServerCount());
        assertEquals(0, empty.currentPowerWatts());
    }
}
