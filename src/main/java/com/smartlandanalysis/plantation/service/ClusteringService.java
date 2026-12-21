package com.smartlandanalysis.plantation.service;

import com.smartlandanalysis.plantation.model.FeatureVector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.Map;

/**
 * ClusteringService — calls the Flask /cluster endpoint to assign a KMeans
 * cluster ID to each land segment's feature vector.
 *
 * Cluster IDs (0–3) are used by AdaptiveWeightEngine to adjust feature
 * weights according to the segment's environmental character:
 *   0 → vegetation-limited
 *   1 → rainfall-stressed / arid
 *   2 → soil/drainage-sensitive
 *   3 → steep / high-elevation
 *
 * Resilience:
 *   If the Flask service is unreachable, falls back to a deterministic
 *   heuristic cluster assignment so the Java pipeline is never blocked.
 *   The fallback logs a warning so the issue is visible in monitoring.
 */
@Service
public class ClusteringService {

    private static final Logger log = LoggerFactory.getLogger(ClusteringService.class);

    @Value("${ml.service.url:http://localhost:5000}")
    private String mlServiceUrl;

    private final RestTemplate restTemplate = new RestTemplate();

    // ─── Main API ─────────────────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    public int getClusterId(FeatureVector vector) {

        try {
            String url = mlServiceUrl + "/cluster";

            Map<String, Object> request = new HashMap<>();
            request.put("temperature",     vector.getTemperature());
            request.put("rainfall",        vector.getRainfall());
            request.put("slope",           vector.getSlope());
            request.put("vegetationIndex", vector.getVegetationIndex());

            Map<String, Object> response =
                restTemplate.postForObject(url, request, Map.class);

            if (response == null || response.get("clusterId") == null)
                throw new RuntimeException("Empty cluster response from ML service");

            return ((Number) response.get("clusterId")).intValue();

        } catch (Exception e) {
            log.warn("ClusteringService: ML /cluster call failed — using heuristic fallback. " +
                     "Reason: {}", e.getMessage());
            return heuristicCluster(vector);
        }
    }

    // ─── Heuristic fallback ───────────────────────────────────────────────────

    /**
     * Deterministic cluster assignment based on threshold rules.
     * Matches the semantic meaning of KMeans clusters from training:
     *   0 → low NDVI (vegetation-limited)
     *   1 → low rainfall (rainfall-stressed)
     *   2 → clay soil / high SOC (drainage-sensitive)
     *   3 → high slope (steep terrain)
     */
    private int heuristicCluster(FeatureVector vector) {
        if (vector.getSlope() > 15.0)           return 3;  // steep
        if (vector.getRainfall() < 600.0)        return 1;  // arid
        if (vector.getVegetationIndex() < 0.35)  return 0;  // low vegetation
        if (vector.getSoilCode() == 1)           return 2;  // clay
        return 0;  // default
    }
}
