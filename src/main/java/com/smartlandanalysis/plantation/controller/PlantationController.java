package com.smartlandanalysis.plantation.controller;

import com.smartlandanalysis.exception.CustomException;
import com.smartlandanalysis.plantation.data.PlantDataLoader;
import com.smartlandanalysis.plantation.dto.ExplainablePlantResponseDTO;
import com.smartlandanalysis.plantation.dto.GlobalPlantRankingDTO;
import com.smartlandanalysis.plantation.dto.OptimizedPlantResponseDTO;
import com.smartlandanalysis.plantation.dto.PlantEvaluationResponseDTO;
import com.smartlandanalysis.plantation.dto.PlantProfileDTO;
import com.smartlandanalysis.plantation.dto.PlantRecommendationResponseDTO;
import com.smartlandanalysis.plantation.model.PlantProfile;
import com.smartlandanalysis.plantation.service.MLService;
import com.smartlandanalysis.plantation.service.PlantationService;
import com.smartlandanalysis.plantation.service.PublicationValidationService;
import com.smartlandanalysis.plantation.service.StoredExplainabilityService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Exposes plant catalogue endpoints and plantation analysis modes.
 */
@RestController
@RequestMapping("/plantation")
public class PlantationController {

    private final PlantationService plantationService;
    private final PlantDataLoader plantDataLoader;
    private final MLService mlService;
    private final PublicationValidationService publicationValidationService;
    private final StoredExplainabilityService storedExplainabilityService;

    public PlantationController(
            PlantationService plantationService,
            PlantDataLoader plantDataLoader,
            MLService mlService,
            PublicationValidationService publicationValidationService,
            StoredExplainabilityService storedExplainabilityService) {
        this.plantationService = plantationService;
        this.plantDataLoader = plantDataLoader;
        this.mlService = mlService;
        this.publicationValidationService = publicationValidationService;
        this.storedExplainabilityService = storedExplainabilityService;
    }

    @GetMapping("/validation-status")
    public ResponseEntity<Map<String, Object>> getValidationStatus() {
        return ResponseEntity.ok(publicationValidationService.getValidationStatus());
    }

    @GetMapping("/empirical-validation-summary")
    public ResponseEntity<Map<String, Object>> getEmpiricalValidationSummary() {
        return ResponseEntity.ok(publicationValidationService.getEmpiricalValidationSummary());
    }

    @GetMapping("/model-accuracy")
    public ResponseEntity<Map<String, Object>> getModelAccuracy() {
        return ResponseEntity.ok(mlService.getModelAccuracy());
    }

    @GetMapping("/plants")
    public List<PlantProfileDTO> getPlants() {
        return plantDataLoader.loadPlants().stream()
                .map(this::toDTO)
                .collect(Collectors.toList());
    }

    @PostMapping("/plants")
    public ResponseEntity<List<PlantProfileDTO>> addPlant(@RequestBody PlantProfile plant) {
        if (plant.getName() == null || plant.getName().isBlank()) {
            throw new CustomException("Plant name is required.");
        }

        try {
            plantDataLoader.saveCustomPlant(plant);
        } catch (IllegalArgumentException e) {
            throw new CustomException(e.getMessage());
        } catch (Exception e) {
            throw new CustomException("Failed to save plant: " + e.getMessage());
        }

        return ResponseEntity.ok(getPlants());
    }

    @DeleteMapping("/plants/{name}")
    public ResponseEntity<Map<String, String>> deletePlant(@PathVariable String name) {
        try {
            plantDataLoader.deleteCustomPlant(name);
        } catch (IllegalArgumentException e) {
            throw new CustomException(e.getMessage());
        } catch (Exception e) {
            throw new CustomException("Failed to delete plant: " + e.getMessage());
        }

        return ResponseEntity.ok(Map.of("message", "Plant '" + name + "' deleted."));
    }

    @GetMapping("/evaluate")
    public List<PlantEvaluationResponseDTO> evaluatePlant(
            @RequestParam Long landPlotId,
            @RequestParam String plantName) {
        return plantationService.evaluatePlant(landPlotId, plantName);
    }

    @GetMapping("/recommend/{landPlotId}")
    public List<PlantRecommendationResponseDTO> recommendPlants(@PathVariable Long landPlotId) {
        return plantationService.recommendPlants(landPlotId);
    }

    @GetMapping("/global-ranking/{landPlotId}")
    public List<GlobalPlantRankingDTO> getGlobalRanking(@PathVariable Long landPlotId) {
        return plantationService.getGlobalRanking(landPlotId);
    }

    @GetMapping("/optimized/{landPlotId}")
    public List<OptimizedPlantResponseDTO> getOptimizedPlan(@PathVariable Long landPlotId) {
        return plantationService.getOptimizedPlan(landPlotId);
    }

    @GetMapping("/explain/{landPlotId}")
    public List<ExplainablePlantResponseDTO> getExplainablePlan(@PathVariable Long landPlotId) {
        return plantationService.getExplainablePlan(landPlotId);
    }

    /**
     * Loads previously persisted analysis results as an explainable plan without re-running analysis.
     * Enables viewing/exporting historic results from the UI.
     */
    @GetMapping("/explain-stored/{landPlotId}")
    public List<ExplainablePlantResponseDTO> getStoredExplainablePlan(@PathVariable Long landPlotId) {
        return storedExplainabilityService.getStoredExplainablePlan(landPlotId);
    }

    @GetMapping("/explain-stored/{landPlotId}/plant/{plantName}")
    public ExplainablePlantResponseDTO getStoredExplainablePlanForPlant(
            @PathVariable Long landPlotId,
            @PathVariable String plantName) {
        return storedExplainabilityService.getStoredExplainablePlanForPlant(landPlotId, plantName);
    }

    @GetMapping("/esca-portfolio/{landPlotId}")
    public ResponseEntity<Map<String, Object>> optimizeEscaPortfolio(
            @PathVariable Long landPlotId,
            @RequestParam(defaultValue = "0.45") double wMax) {
        return ResponseEntity.ok(plantationService.optimizeMultiSpeciesPortfolio(landPlotId, wMax));
    }

    private PlantProfileDTO toDTO(PlantProfile plant) {
        return new PlantProfileDTO(
                plant.getName(),
                plant.getSoilType(),
                plant.getMinTemperature(),
                plant.getMaxTemperature(),
                plant.getMinRainfall(),
                plant.getMaxRainfall(),
                plant.getMaxSlope(),
                plant.getPlantSpacing(),
                plant.getRowSpacing(),
                plant.getYieldFactor(),
                plant.getScientificName(),
                plant.getTreegoerMatched(),
                plant.getEnvelopeProvenance()
        );
    }
}
