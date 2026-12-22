package com.smartlandanalysis.plantation.data;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.smartlandanalysis.plantation.model.PlantProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * PlantDataLoader — reads plant profiles from classpath and optional runtime file:
 *   1. plants.json        (classpath, built-in 42 profiles — read-only)
 *   2. custom_plants.json (file-system beside JAR — disabled by default unless
 *                          plantation.custom-plants.enabled=true)
 *
 * In default research/strict mode only the versioned 42-profile plants.json
 * catalog is loaded so unversioned local overrides cannot alter evaluations.
 */
@Component
public class PlantDataLoader {

    private static final Logger log = LoggerFactory.getLogger(PlantDataLoader.class);
    private static final String CUSTOM_FILE = "custom_plants.json";

    @Value("${plantation.custom-plants.enabled:false}")
    private boolean customPlantsEnabled;

    private final ObjectMapper objectMapper = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    // Load built-in profiles (plus custom overrides only when explicitly enabled)
    public List<PlantProfile> loadPlants() {
        List<PlantProfile> builtin = loadBuiltin();
        if (!customPlantsEnabled) {
            return builtin;
        }
        List<PlantProfile> custom  = loadCustom();
        List<PlantProfile> merged  = new ArrayList<>(custom);
        for (PlantProfile bp : builtin) {
            boolean alreadyPresent = merged.stream()
                    .anyMatch(cp -> cp.getName().equalsIgnoreCase(bp.getName()));
            if (!alreadyPresent) merged.add(bp);
        }
        return merged;
    }

    // Append a new custom plant (only when custom-plants mode is enabled)
    public void saveCustomPlant(PlantProfile plant) throws Exception {
        if (!customPlantsEnabled) {
            throw new IllegalArgumentException(
                    "Custom plant overrides are disabled (plantation.custom-plants.enabled=false).");
        }
        List<PlantProfile> all = loadPlants();
        boolean exists = all.stream()
                .anyMatch(p -> p.getName().equalsIgnoreCase(plant.getName()));
        if (exists) throw new IllegalArgumentException(
                "A plant named '" + plant.getName() + "' already exists.");
        List<PlantProfile> custom = loadCustom();
        custom.add(plant);
        objectMapper.writeValue(customFilePath().toFile(), custom);
        log.info("Custom plant '{}' saved to {}", plant.getName(), customFilePath());
    }

    // Remove a custom plant by name (only when custom-plants mode is enabled)
    public void deleteCustomPlant(String plantName) throws Exception {
        if (!customPlantsEnabled) {
            throw new IllegalArgumentException(
                    "Custom plant overrides are disabled (plantation.custom-plants.enabled=false).");
        }
        List<PlantProfile> custom = loadCustom();
        boolean removed = custom.removeIf(p -> p.getName().equalsIgnoreCase(plantName));
        if (!removed) throw new IllegalArgumentException(
                "'" + plantName + "' is a built-in plant and cannot be deleted.");
        objectMapper.writeValue(customFilePath().toFile(), custom);
        log.info("Custom plant '{}' removed.", plantName);
    }

    // Names of built-in plants (UI uses this to disable delete on them)
    public List<String> getBuiltinNames() {
        return loadBuiltin().stream().map(PlantProfile::getName).collect(Collectors.toList());
    }

    private List<PlantProfile> loadBuiltin() {
        try {
            InputStream stream = new ClassPathResource("plants.json").getInputStream();
            return objectMapper.readValue(stream, new TypeReference<List<PlantProfile>>() {});
        } catch (Exception e) {
            log.error("Failed to load built-in plants.json: {}", e.getMessage());
            return List.of();
        }
    }

    private List<PlantProfile> loadCustom() {
        File file = customFilePath().toFile();
        if (!file.exists()) return new ArrayList<>();
        try {
            return objectMapper.readValue(file, new TypeReference<List<PlantProfile>>() {});
        } catch (Exception e) {
            log.warn("Could not read {}: {}", CUSTOM_FILE, e.getMessage());
            return new ArrayList<>();
        }
    }

    private Path customFilePath() {
        return Paths.get(System.getProperty("user.dir"), CUSTOM_FILE);
    }
}
