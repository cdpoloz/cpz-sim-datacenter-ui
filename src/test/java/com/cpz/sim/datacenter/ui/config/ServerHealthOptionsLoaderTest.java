package com.cpz.sim.datacenter.ui.config;

import com.cpz.sim.datacenter.health.HealthThreshold;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ServerHealthOptionsLoaderTest {
    @Test
    void loadsAllThreeBandsFromTheDistributedProperties() throws IOException {
        var options = ServerHealthOptionsLoader.load(distributedProperties());
        assertEquals(new HealthThreshold(.90, .85), options.utilizationThreshold());
        assertEquals(new HealthThreshold(80, 75), options.temperatureThreshold());
        assertEquals(new HealthThreshold(100, 95), options.criticalTemperatureThreshold());
    }

    @Test
    void missingCriticalThresholdFailsInsteadOfDisablingTheBand() throws IOException {
        var properties = distributedProperties();
        String key = "simulation.health.temperature.critical-recovery-threshold-celsius";
        properties.remove(key);
        var error = assertThrows(NullPointerException.class, () -> ServerHealthOptionsLoader.load(properties));
        assertEquals(key, error.getMessage());
    }

    @ParameterizedTest
    @CsvSource({
            "utilization.alert-threshold, 1.1",
            "utilization.recovery-threshold, -0.1",
            "temperature.recovery-threshold-celsius, 80",
            "temperature.alert-threshold-celsius, ''",
            "temperature.alert-threshold-celsius, Infinity",
            "temperature.critical-alert-threshold-celsius, NaN",
            "temperature.critical-alert-threshold-celsius, 80",
            "temperature.critical-recovery-threshold-celsius, 79"
    })
    void rejectsInvalidThresholds(String keySuffix, String value) throws IOException {
        var properties = distributedProperties();
        properties.setProperty("simulation.health." + keySuffix, value);
        assertThrows(IllegalArgumentException.class, () -> ServerHealthOptionsLoader.load(properties));
    }

    private static Properties distributedProperties() throws IOException {
        var properties = new Properties();
        try (var reader = Files.newBufferedReader(Path.of("data/config.properties"))) {
            properties.load(reader);
        }
        return properties;
    }
}
