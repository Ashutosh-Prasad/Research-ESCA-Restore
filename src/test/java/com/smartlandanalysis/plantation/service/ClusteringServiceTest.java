package com.smartlandanalysis.plantation.service;

import com.smartlandanalysis.plantation.model.FeatureVector;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClusteringServiceTest {

    @Test
    void heuristicClusterMatchesFlaskDeMartonneAndSlopeRegimes() {
        ClusteringService svc = new ClusteringService();
        // Steep slope >= 20 -> regime 3
        assertEquals(3, (int) ReflectionTestUtils.invokeMethod(
                svc, "heuristicCluster", new FeatureVector(3, 25.0, 1500.0, 20.0, 0.7)));
        // Arid AI_DM = 400 / (25 + 10) = 11.43 < 20 -> regime 1
        assertEquals(1, (int) ReflectionTestUtils.invokeMethod(
                svc, "heuristicCluster", new FeatureVector(2, 25.0, 400.0, 5.0, 0.2)));
        // Semi-arid / transitional AI_DM = 900 / (25 + 10) = 25.71 in [20, 35) -> regime 2
        assertEquals(2, (int) ReflectionTestUtils.invokeMethod(
                svc, "heuristicCluster", new FeatureVector(1, 25.0, 900.0, 5.0, 0.4)));
        // Humid AI_DM = 1600 / (25 + 10) = 45.71 >= 35 -> regime 0
        assertEquals(0, (int) ReflectionTestUtils.invokeMethod(
                svc, "heuristicCluster", new FeatureVector(3, 25.0, 1600.0, 5.0, 0.8)));
    }
}
