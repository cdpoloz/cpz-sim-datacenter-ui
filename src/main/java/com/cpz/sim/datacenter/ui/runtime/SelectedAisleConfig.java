package com.cpz.sim.datacenter.ui.runtime;

import com.cpz.processing.controls.core.util.JsonConfigSupport;
import processing.core.PApplet;
import processing.data.JSONObject;

import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;

final class SelectedAisleConfig {
    private static final String CONFIG_PATH = "data/config/selectedAisle.json";
    private static final String DIRECTIONS_KEY = "airflowArrowDirectionByAisle";
    static final SelectedAisleConfig DEFAULT = new SelectedAisleConfig(Map.of());

    enum ArrowDirection { TOP, BOTTOM, BOTH }

    private final Map<String, ArrowDirection> directions;

    private SelectedAisleConfig(Map<String, ArrowDirection> directions) {
        this.directions = Map.copyOf(directions);
    }

    static SelectedAisleConfig load(PApplet sketch) {
        return load(sketch, CONFIG_PATH);
    }

    static SelectedAisleConfig load(PApplet sketch, String path) {
        if (Files.notExists(sketch.sketchFile(path).toPath())) return DEFAULT;
        var root = JsonConfigSupport.loadRequiredObject(sketch, path, "selected aisle");
        if (!root.hasKey(DIRECTIONS_KEY)) return DEFAULT;
        if (!(root.get(DIRECTIONS_KEY) instanceof JSONObject entries)) {
            throw new IllegalArgumentException("Invalid '" + DIRECTIONS_KEY + "' value in " + path
                    + ": expected an object.");
        }
        var directions = new HashMap<String, ArrowDirection>();
        for (Object key : entries.keys()) {
            String code = (String) key;
            Object value = entries.get(code);
            try {
                directions.put(code, ArrowDirection.valueOf(String.valueOf(value)));
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("Invalid '" + DIRECTIONS_KEY + "." + code + "' value in "
                        + path + ": " + value + ". Expected TOP, BOTTOM or BOTH.", ex);
            }
        }
        return new SelectedAisleConfig(directions);
    }

    ArrowDirection airflowArrowDirection(String aisleCode) {
        return directions.getOrDefault(aisleCode, ArrowDirection.TOP);
    }
}
