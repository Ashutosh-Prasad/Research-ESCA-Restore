package com.smartlandanalysis.plantation.data;

import com.smartlandanalysis.plantation.model.PlantProfile;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlantDataLoaderTest {

    @Test
    void builtinPlantCatalogIncludesExpandedIndianSpeciesSet() {
        PlantDataLoader loader = new PlantDataLoader();
        List<PlantProfile> plants = loader.loadPlants();

        assertTrue(plants.size() >= 20,
                "Expected at least 20 built-in species for Phase 4 expansion, but found " + plants.size());

        Set<String> names = plants.stream()
                .map(PlantProfile::getName)
                .collect(Collectors.toSet());

        assertTrue(names.contains("Guava"), "Guava should be present in the built-in species catalog");
        assertTrue(names.contains("Banana"), "Banana should be present in the built-in species catalog");
        assertTrue(names.contains("Pineapple"), "Pineapple should be present in the built-in species catalog");
    }

    @Test
    void builtinPlantProfilesHaveValidScoringParameters() {
        List<PlantProfile> plants = new PlantDataLoader().loadPlants();
        Set<String> normalizedNames = plants.stream()
                .map(PlantProfile::getName)
                .map(String::toLowerCase)
                .collect(Collectors.toSet());

        assertEquals(plants.size(), normalizedNames.size(), "Built-in plant names must be unique");

        for (PlantProfile plant : plants) {
            assertNotNull(plant.getName(), "Plant name must be present");
            assertFalse(plant.getName().isBlank(), "Plant name must not be blank");
            assertNotNull(plant.getSoilType(), plant.getName() + " must define a soil type");
            assertFalse(plant.getSoilType().isBlank(), plant.getName() + " soil type must not be blank");
            assertTrue(plant.getMinTemperature() <= plant.getMaxTemperature(),
                    plant.getName() + " temperature range is inverted");
            assertTrue(plant.getMinRainfall() <= plant.getMaxRainfall(),
                    plant.getName() + " rainfall range is inverted");
            assertTrue(plant.getMaxSlope() > 0, plant.getName() + " must allow a positive slope");
            assertTrue(plant.getPlantSpacing() > 0, plant.getName() + " must have positive plant spacing");
            assertTrue(plant.getRowSpacing() > 0, plant.getName() + " must have positive row spacing");
            assertTrue(plant.getYieldFactor() > 0 && plant.getYieldFactor() <= 1,
                    plant.getName() + " yield factor must be in (0, 1]");
            assertNotNull(plant.getRuntimeIndexed(), plant.getName() + " must declare runtimeIndexed");
        }
        long runtimeIndexedCount = plants.stream().filter(p -> Boolean.TRUE.equals(p.getRuntimeIndexed())).count();
        assertEquals(27L, runtimeIndexedCount, "Expected exactly 27 profiles indexed in runtime esca_species_db.json");
    }

    @Test
    void customPlantOverridesAreDisabledByDefault() {
        PlantDataLoader loader = new PlantDataLoader();
        PlantProfile custom = new PlantProfile();
        custom.setName("UnverifiedCustomTree");
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> loader.saveCustomPlant(custom));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> loader.deleteCustomPlant("UnverifiedCustomTree"));
        assertEquals(42, loader.loadPlants().size());
    }
}
