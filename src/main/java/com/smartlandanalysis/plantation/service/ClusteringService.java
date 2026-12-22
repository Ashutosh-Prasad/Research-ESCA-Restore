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
 * ClusteringService — calls the Flask /cluster endpoint to assign a De Martonne
 * ecoclimatic aridity + terrain regime ID to each land segment's feature vector.
 *
 * Regime IDs (0–3) match ml/app.py exactly and are used by AdaptiveWeightEngine
 * solely in opt-in compatibility fallback mode:
 *   0 → Humid-Tropical-High-Moisture      (slope < 20°, AI_DM >= 35)
 *   1 → Arid-Drought-Stressed             (slope < 20°, AI_DM < 20)
 *   2 → Semi-Arid-SubHumid-Transitional   (slope < 20°, 20 <= AI_DM < 35)
 *   3 → Steep-Montane-Erosion-Sensitive   (slope >= 20°)
 *
 * Resilience:
 *   If the Flask service is unreachable, falls back to the identical
 *   deterministic De Martonne + slope rule so callers receive consistent IDs.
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
     * Deterministic ecoclimatic regime assignment matching ml/app.py /cluster:
     *   3 → Steep-Montane-Erosion-Sensitive   (slope >= 20°)
     *   1 → Arid-Drought-Stressed             (AI_DM < 20)
     *   2 → Semi-Arid-SubHumid-Transitional   (20 <= AI_DM < 35)
     *   0 → Humid-Tropical-High-Moisture      (AI_DM >= 35)
     * where AI_DM = P / max(1.0, T + 10.0) (De Martonne 1926).
     */
    private int heuristicCluster(FeatureVector vector) {
        if (vector.getSlope() >= 20.0) {
            return 3;  // Steep-Montane-Erosion-Sensitive
        }
        double aiDm = vector.getRainfall() / Math.max(1.0, vector.getTemperature() + 10.0);
        if (aiDm < 20.0) {
            return 1;  // Arid-Drought-Stressed
        }
        if (aiDm < 35.0) {
            return 2;  // Semi-Arid-SubHumid-Transitional
        }
        return 0;  // Humid-Tropical-High-Moisture
    }
}
