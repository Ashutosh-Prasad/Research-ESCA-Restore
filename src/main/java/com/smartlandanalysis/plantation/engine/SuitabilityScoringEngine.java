package com.smartlandanalysis.plantation.engine;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.plantation.model.FeatureVector;
import com.smartlandanalysis.plantation.model.PlantProfile;
import com.smartlandanalysis.plantation.model.WeightVector;
import org.springframework.stereotype.Component;

/**
 * SuitabilityScoringEngine — rule-based agronomic scoring.
 *
 * Computes a weighted similarity score (0–100) for a single
 * segment–plant pair using domain rules encoded in SimilarityUtils.
 *
 * Output scale:
 *   score = Σ (featureSimilarity_i × weight_i) × 100
 *
 * The weights come from AdaptiveWeightEngine (cluster-aware), so the
 * same engine produces different feature emphasis depending on which
 * environmental cluster the segment belongs to.
 *
 * This class is intentionally kept stateless and single-responsibility
 * so it can be unit-tested independently of the full pipeline.
 */
@Component
public class SuitabilityScoringEngine {

    /**
     * Calculate the rule-based suitability score.
     *
     * @return score on 0–100 scale
     */
    public double calculateScore(LandSegment segment,
                                 FeatureVector vector,
                                 WeightVector weights,
                                 PlantProfile plant) {

        double soilSim  = SimilarityUtils.soilSimilarity(
                              segment.getSoilType(), plant.getSoilType());

        double tempSim  = SimilarityUtils.rangeSimilarity(
                              vector.getTemperature(),
                              plant.getMinTemperature(),
                              plant.getMaxTemperature());

        double rainSim  = SimilarityUtils.rangeSimilarity(
                              vector.getRainfall(),
                              plant.getMinRainfall(),
                              plant.getMaxRainfall());

        double slopeSim = SimilarityUtils.slopeSimilarity(
                              vector.getSlope(),
                              plant.getMaxSlope());

        double vegSim   = SimilarityUtils.vegetationSimilarity(
                              vector.getVegetationIndex());

        double weighted = (soilSim  * weights.getSoilWeight())
                        + (tempSim  * weights.getTemperatureWeight())
                        + (rainSim  * weights.getRainfallWeight())
                        + (slopeSim * weights.getSlopeWeight())
                        + (vegSim   * weights.getVegetationWeight());

        // Normalise to [0, 100]
        return Math.max(0.0, Math.min(100.0, weighted * 100.0));
    }
}
