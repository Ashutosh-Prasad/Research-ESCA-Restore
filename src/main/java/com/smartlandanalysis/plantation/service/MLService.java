package com.smartlandanalysis.plantation.service;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.plantation.model.FeatureVector;
import com.smartlandanalysis.plantation.model.PlantProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Spring Boot client for the ESCA-Restore Python Flask ML microservice.
 */
@Service
public class MLService {

    private static final Logger log = LoggerFactory.getLogger(MLService.class);

    @Value("${ml.service.url:http://localhost:5000}")
    private String mlServiceUrl;

    private final RestTemplate restTemplate;

    public MLService() {
        this.restTemplate = new RestTemplate();
    }

    @Autowired
    public MLService(RestTemplate restTemplate) {
        this.restTemplate = restTemplate != null ? restTemplate : new RestTemplate();
    }

    public record EscaStage0Result(
            double plantableProbability,
            String surfaceType,
            double beliefPlantable,
            double plausibilityPlantable,
            double conflictMassK,
            double epistemicVacuityTheta,
            String surfaceDecision
    ) {}

    public record EscaSurvivalPrediction(
            String speciesResolved,
            boolean treegoerMatched,
            double predictedSurvivalProb,
            double survivalScore100,
            double conformal90Lower,
            double conformal90Upper,
            double aoaDissimilarityIndex,
            boolean insideAoa,
            String threeWayDecision
    ) {}

    @SuppressWarnings("unchecked")
    public double predictSuitability(FeatureVector vector) {
        String url = mlServiceUrl + "/predict";

        Map<String, Object> request = new HashMap<>();
        request.put("soilType", mapSoilCodeToName(vector.getSoilCode()));
        request.put("temperature", vector.getTemperature());
        request.put("rainfall", vector.getRainfall());
        request.put("slope", vector.getSlope());
        request.put("vegetationIndex", vector.getVegetationIndex());

        Map<String, Object> response = restTemplate.postForObject(url, request, Map.class);
        if (response == null || response.get("mlScore") == null) {
            throw new RuntimeException("Empty response from ML /predict");
        }
        double rawScore = ((Number) response.get("mlScore")).doubleValue();
        return Math.max(0.0, Math.min(100.0, rawScore));
    }

    @SuppressWarnings("unchecked")
    public EscaSurvivalPrediction predictSpeciesSurvival(
            LandSegment segment, FeatureVector vector, PlantProfile plant) {
        String url = mlServiceUrl + "/esca/predict-survival";
        String speciesName = plant.getScientificName() != null && !plant.getScientificName().isBlank()
                ? plant.getScientificName()
                : plant.getName();

        Map<String, Object> request = new HashMap<>();
        request.put("speciesName", speciesName);
        request.put("plantName", plant.getName());
        request.put("temperature", vector.getTemperature());
        request.put("rainfall", vector.getRainfall());
        request.put("slope", vector.getSlope());
        request.put("vegetationIndex", vector.getVegetationIndex());
        request.put("durationMonths", 24.0);
        if (segment != null) {
            request.put("elevation", segment.getElevation());
        }

        Map<String, Object> response = restTemplate.postForObject(url, request, Map.class);
        if (response == null || response.get("predictedSurvivalProb") == null) {
            throw new RuntimeException("Invalid response from /esca/predict-survival");
        }

        return new EscaSurvivalPrediction(
                String.valueOf(response.getOrDefault("speciesResolved", speciesName)),
                Boolean.TRUE.equals(response.get("treegoerMatched")),
                ((Number) response.get("predictedSurvivalProb")).doubleValue(),
                ((Number) response.getOrDefault("survivalScore100",
                        ((Number) response.get("predictedSurvivalProb")).doubleValue() * 100.0)).doubleValue(),
                ((Number) response.getOrDefault("conformal90Lower", 0.0)).doubleValue(),
                ((Number) response.getOrDefault("conformal90Upper", 1.0)).doubleValue(),
                ((Number) response.getOrDefault("aoaDissimilarityIndex", 1.0)).doubleValue(),
                Boolean.TRUE.equals(response.get("insideAoa")),
                String.valueOf(response.getOrDefault("threeWayDecision", "DEFER_FIELD_AUDIT"))
        );
    }

    @SuppressWarnings("unchecked")
    public EscaStage0Result screenStage0(Map<String, Object> payload) {
        String url = mlServiceUrl + "/esca/screen";
        Map<String, Object> response = restTemplate.postForObject(url, payload, Map.class);
        if (response == null || response.get("plantableProbability") == null) {
            throw new RuntimeException("Invalid response from /esca/screen");
        }
        return new EscaStage0Result(
                ((Number) response.get("plantableProbability")).doubleValue(),
                String.valueOf(response.getOrDefault("surfaceType", "UNKNOWN")),
                ((Number) response.getOrDefault("beliefPlantable", 0.0)).doubleValue(),
                ((Number) response.getOrDefault("plausibilityPlantable", 1.0)).doubleValue(),
                ((Number) response.getOrDefault("conflictMassK", 0.0)).doubleValue(),
                ((Number) response.getOrDefault("epistemicVacuityTheta", 1.0)).doubleValue(),
                String.valueOf(response.getOrDefault("surfaceDecision", "AUDIT_CONFLICT"))
        );
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> optimizePortfolio(
            LandSegment segment, List<String> candidateSpecies, double wMax) {
        String url = mlServiceUrl + "/esca/optimize-portfolio";
        Map<String, Object> request = new HashMap<>();
        request.put("temperature", segment.getTemperature());
        request.put("rainfall", segment.getRainfall());
        request.put("elevation", segment.getElevation());
        request.put("slope", segment.getSlope());
        request.put("vegetationIndex", segment.getVegetationIndex());
        request.put("wMax", wMax);
        request.put("durationMonths", 24.0);
        if (candidateSpecies != null && !candidateSpecies.isEmpty()) {
            request.put("candidateSpecies", candidateSpecies);
        }
        Map<String, Object> response = restTemplate.postForObject(url, request, Map.class);
        if (response == null) {
            throw new RuntimeException("Empty response from /esca/optimize-portfolio");
        }
        return response;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> getModelAccuracy() {
        try {
            String url = mlServiceUrl + "/accuracy";
            Map<String, Object> response = restTemplate.getForObject(url, Map.class);
            if (response == null) {
                return Map.of("error", "Empty response from /accuracy");
            }
            return response;
        } catch (Exception e) {
            log.warn("Could not fetch model accuracy from Flask: {}", e.getMessage());
            return Map.of("error", "ML service unavailable: " + e.getMessage());
        }
    }

    private String mapSoilCodeToName(int soilCode) {
        return switch (soilCode) {
            case 1 -> "clay";
            case 2 -> "sandy";
            case 3 -> "loamy";
            default -> "loamy";
        };
    }
}
