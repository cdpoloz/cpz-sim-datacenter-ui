package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.controls.geometry.ResolvedBounds;
import com.cpz.sim.datacenter.config.definition.DatacenterLayoutDefinition;
import com.cpz.sim.datacenter.config.definition.RackDefinition;
import com.cpz.sim.datacenter.model.RackLocation;
import com.cpz.sim.datacenter.snapshot.RackOperationalSnapshot;
import com.cpz.sim.datacenter.ui.simulation.TemperatureRange;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AisleFloorGradientTest {
    private static final TemperatureRange RANGE = new TemperatureRange(24, 74);
    private static final int BLUE = 0xff2672c5;
    private static final int MIDPOINT = 0xff933996;
    private static final int MAGENTA = 0xffff0066;

    @Test
    void matchesLayoutRowsAndKeepsMissingBandsBetweenStrips() {
        var room = room(
                rack("A", "A1", "01"), rack("B", "B7", "01"),
                rack("A", "A2", "02"), rack("B", "B2", "02"),
                rack("C", "C3", "03"),
                rack("A", "A4", "04"));
        var geometry = perspective(room, "A", "B");
        var data = snapshots(
                sample("A", "A1", 1, 1, 34), sample("B", "B7", 9, 9, 64),
                sample("A", "A2", 0, 0, 24), sample("A", "A4", 1, 1, 84),
                sample("C", "C3", 1, 1, 49));

        var strips = AisleFloorGradient.strips(geometry, data, RANGE);
        assertEquals(List.of(
                List.of(stop(0, MIDPOINT), stop(.125f, MIDPOINT), stop(.375f, BLUE), stop(.5f, BLUE)),
                List.of(stop(.75f, MAGENTA), stop(.875f, MAGENTA), stop(1, MAGENTA))), strips);

        var firstRack = geometry.racks().getFirst();
        float baseCenterY = firstRack.side().b().interpolate(firstRack.side().c(), .5f).y();
        float floorSampleY = geometry.floor().a().interpolate(geometry.floor().d(), strips.getFirst().get(1).depth()).y();
        assertEquals(baseCenterY, floorSampleY, .001f);
    }

    @Test
    void usesAvailableRacksAcrossAnyNumberOfColumnsAndIncludesAmbient() {
        var room = room(rack("A", "A1", "01"), rack("B", "B1", "01"), rack("C", "C1", "01"),
                rack("B", "B2", "02"));
        var data = snapshots(sample("A", "A1", 4, 0, 24), sample("B", "B1", 0, 0, 24),
                sample("C", "C1", 1, 1, 99), sample("B", "B2", 1, 1, 74));

        var shared = AisleFloorGradient.strips(perspective(room, "A", "B", "C"), data, RANGE);
        assertEquals(List.of(List.of(stop(0, MIDPOINT), stop(.25f, MIDPOINT),
                stop(.75f, MAGENTA), stop(1, MAGENTA))), shared);

        var single = AisleFloorGradient.strips(perspective(room, "A"), data, RANGE);
        assertEquals(List.of(List.of(stop(0, BLUE), stop(.25f, BLUE), stop(.5f, BLUE))), single);
        assertTrue(AisleFloorGradient.strips(perspective(room, "A"), Map.of(), RANGE).isEmpty());
    }

    @Test
    void mapsTheSharedPaletteWithClampedEndpoints() {
        assertEquals(BLUE, RackDisplay.thermalColor(14, RANGE));
        assertEquals(BLUE, RackDisplay.thermalColor(24, RANGE));
        assertEquals(MIDPOINT, RackDisplay.thermalColor(49, RANGE));
        assertEquals(MAGENTA, RackDisplay.thermalColor(74, RANGE));
        assertEquals(MAGENTA, RackDisplay.thermalColor(84, RANGE));
        assertEquals(BLUE, RackDisplay.thermalColor(74, new TemperatureRange(24, 24)));
    }

    private static AisleFloorGradient.Stop stop(float depth, int color) {
        return new AisleFloorGradient.Stop(depth, color);
    }

    private static RoomMap room(RackDefinition... racks) {
        return new RoomMap(new DatacenterLayoutDefinition(null, List.of(), List.of(racks)));
    }

    private static AislePerspective perspective(RoomMap room, String... columns) {
        return AislePerspective.project(room, List.of(columns), new ResolvedBounds(0, 0, 400, 400));
    }

    private static RackDefinition rack(String column, String code, String row) {
        return new RackDefinition(code, column, row, List.of("S1"));
    }

    private static Map<RackLocation, RackOperationalSnapshot> snapshots(RackOperationalSnapshot... racks) {
        return Stream.of(racks).collect(Collectors.toMap(RackOperationalSnapshot::location, rack -> rack));
    }

    private static RackOperationalSnapshot sample(String column, String code, int installed, int online, double value) {
        return new RackOperationalSnapshot(new RackLocation(column, code), installed, online, 0, 0, 0,
                online > 0 ? value : Double.NaN, value, online > 0 ? .5 : Double.NaN);
    }
}
