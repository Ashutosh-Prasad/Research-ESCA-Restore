package com.smartlandanalysis.plantation.engine;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.plantation.model.FeatureVector;
import com.smartlandanalysis.plantation.model.PlantProfile;
import com.smartlandanalysis.plantation.model.WeightVector;
import com.smartlandanalysis.plantation.service.MLService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HybridScoringEngineTest {

    @Test
    void nonPlantableConcreteSegmentsAreHeavilyPenalized() {
        HybridScoringEngine engine = new HybridScoringEngine(
                new SuitabilityScoringEngine(),
                new MLService() {
                    @Override
                    public double predictSuitability(FeatureVector vector) {
                        return 95.0;
                    }
                }
        );

        LandSegment segment = new LandSegment();
        segment.setSurfaceType("CONCRETE");
        segment.setPlantableAreaFraction(0.0);
        segment.setNonPlantableReason("concrete/asphalt paved surface");
        segment.setTerrainHazard(true);
        segment.setExternalFloodProne(true);
        segment.setSlope(26.0);

        FeatureVector vector = new FeatureVector(3, 24.0, 1200.0, 6.0, 0.82);
        WeightVector weights = new WeightVector(0.2, 0.2, 0.2, 0.2, 0.2);

        PlantProfile plant = new PlantProfile();
        plant.setName("Test Plant");
        plant.setSoilType("loamy");
        plant.setMinTemperature(18.0);
        plant.setMaxTemperature(32.0);
        plant.setMinRainfall(700.0);
        plant.setMaxRainfall(1800.0);
        plant.setMaxSlope(12.0);
        plant.setYieldFactor(1.0);

        double score = engine.computeHybridScore(segment, vector, weights, plant, 0.95);

        assertEquals(0.0, score, 1e-9, "Concrete and hazard-prone segments must not receive a plantable score");
    }

    @Test
    void terrainHazardProducesZeroFinalScoreEvenWhenSurfaceIsPlantable() {
        HybridScoringEngine engine = new HybridScoringEngine(
                new SuitabilityScoringEngine(),
                new MLService() {
                    @Override
                    public double predictSuitability(FeatureVector vector) {
                        return 95.0;
                    }
                }
        );

        LandSegment segment = new LandSegment();
        segment.setSurfaceType("PLANTABLE");
        segment.setPlantableAreaFraction(0.9);
        segment.setTerrainHazard(true);

        double score = engine.computeHybridScore(segment, 90.0, 95.0, 1.0);

        assertEquals(0.0, score, 1e-9, "Hazardous terrain must not receive a planting score");
    }

    @Test
    void escaSurvivalScoringPreservesCalibratedScoreAndRespectsNonPlantableGate() {
        HybridScoringEngine engine = new HybridScoringEngine(new SuitabilityScoringEngine(), new MLService());
        MLService.EscaSurvivalPrediction pred = new MLService.EscaSurvivalPrediction(
                "Tectona grandis", true, 0.742, 74.2, 0.52, 0.91, 0.41, true, "RECOMMEND"
        );

        LandSegment safe = new LandSegment();
        safe.setSurfaceType("PLANTABLE");
        safe.setPlantableAreaFraction(0.85);
        safe.setSlope(5.0);
        safe.setDataConfidence(0.90);
        assertEquals(74.2, engine.scoreWithEscaSurvival(safe, pred), 1e-6);

        LandSegment urban = new LandSegment();
        urban.setSurfaceType("BUILDING");
        urban.setPlantableAreaFraction(0.0);
        assertEquals(0.0, engine.scoreWithEscaSurvival(urban, pred), 1e-9);
    }

    @Test
    void escaSurvivalScoringDoesNotScoreUnindexedOrDeferredSpecies() {
        HybridScoringEngine engine = new HybridScoringEngine(new SuitabilityScoringEngine(), new MLService());
        LandSegment safe = new LandSegment();
        safe.setSurfaceType("PLANTABLE");
        safe.setPlantableAreaFraction(0.85);

        MLService.EscaSurvivalPrediction unindexed = new MLService.EscaSurvivalPrediction(
                "Dalbergia sissoo", false, 0.80, 80.0, 0.70, 0.90, 0.20, true, "DEFER_FIELD_AUDIT"
        );
        MLService.EscaSurvivalPrediction deferred = new MLService.EscaSurvivalPrediction(
                "Tectona grandis", true, 0.80, 80.0, 0.40, 0.90, 0.80, false, "DEFER_FIELD_AUDIT"
        );

        assertEquals(0.0, engine.scoreWithEscaSurvival(safe, unindexed), 1e-9);
        assertEquals(0.0, engine.scoreWithEscaSurvival(safe, deferred), 1e-9);
    }
}
