package com.smartlandanalysis.plantation.service;

import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.entity.SuitabilityResult;
import com.smartlandanalysis.plantation.engine.EconomicFeasibilityEngine;
import com.smartlandanalysis.plantation.engine.PlantationOptimizationEngine;
import com.smartlandanalysis.plantation.engine.YieldCalculationEngine;
import com.smartlandanalysis.plantation.model.PlantProfile;
import com.smartlandanalysis.repository.SuitabilityResultRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * PlantationResultPersister — dedicated Spring bean for persisting
 * SuitabilityResult entities.
 *
 * Why a separate class?
 * ─────────────────────────────────────────────────────────────────────────
 * Spring's @Transactional works through AOP proxies. When a method calls
 * another @Transactional method on the SAME bean instance (self-invocation),
 * the call bypasses the proxy and the annotation is ignored.
 *
 * PlantationService.getExplainablePlan() is @Transactional and needs to
 * call persistResult() in a separate REQUIRES_NEW transaction (so each
 * result is committed independently). By extracting persistResult into
 * this separate Spring-managed bean, the proxy intercepts the call
 * correctly and REQUIRES_NEW propagation works as intended.
 * ─────────────────────────────────────────────────────────────────────────
 */
@Service
public class PlantationResultPersister {

    private final SuitabilityResultRepository suitabilityResultRepository;
    private final YieldCalculationEngine yieldCalculationEngine;
    private final PlantationOptimizationEngine optimizationEngine;

    public PlantationResultPersister(
            SuitabilityResultRepository suitabilityResultRepository,
            YieldCalculationEngine yieldCalculationEngine,
            PlantationOptimizationEngine optimizationEngine) {
        this.suitabilityResultRepository = suitabilityResultRepository;
        this.yieldCalculationEngine = yieldCalculationEngine;
        this.optimizationEngine = optimizationEngine;
    }

    /**
     * Upserts a SuitabilityResult for a segment–plant pair.
     * REQUIRES_NEW ensures this commits independently of the caller's transaction.
     *
     * @param segment     the land segment being evaluated
     * @param plant       the plant profile being scored
     * @param ruleScore   rule-based component score (0–100)
     * @param mlScore     ML model component score (0–100)
     * @param hybridScore final confidence-adjusted hybrid score (0–100)
     * @param clusterId   De Martonne/terrain ecoclimatic regime ID assigned to this segment (-1 if blocked/unassigned)
     * @param fr          economic feasibility evaluation result
     */
    // Note: legacy column/field `yieldPerSegment` stores expected surviving stem count
    // (estimatedPlantCount × hybridScore / 100) for backward-compatible DB/JSON schemas.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void save(LandSegment segment,
                     PlantProfile plant,
                     double ruleScore,
                     double mlScore,
                     double hybridScore,
                     int clusterId,
                     EconomicFeasibilityEngine.FeasibilityResult fr) {

        // Delete existing result for same segment+plant (upsert pattern)
        suitabilityResultRepository
            .findBySegmentIdAndPlantName(segment.getId(), plant.getName())
            .ifPresent(suitabilityResultRepository::delete);

        SuitabilityResult result = new SuitabilityResult();
        result.setSegment(segment);
        result.setPlantName(plant.getName());
        result.setRuleScore(ruleScore);
        result.setMlScore(mlScore);
        result.setHybridScore(hybridScore);
        result.setClusterId(clusterId);
        result.setEconomicallyFeasible(fr.feasible());
        result.setInfeasibilityReason(fr.reason());

        // Calculate and set yield-related fields
        double segmentAreaHectares = (segment.getPlantableAreaHectares() != null
                && segment.getPlantableAreaHectares() > 0
                && segment.getPlantableAreaFraction() > 0)
                ? segment.getPlantableAreaHectares() / segment.getPlantableAreaFraction()
                : 0.0;

        double slopeAdjustedDensity = optimizationEngine.calculateDensityForSlope(plant, segment.getSlope());
        double plantableAreaHa = fr.feasible()
                ? segmentAreaHectares * segment.getPlantableAreaFraction()
                : 0.0;
        double estimatedPlantCount = plantableAreaHa * slopeAdjustedDensity;
        double survivingStemCount = fr.feasible()
                ? estimatedPlantCount * (Math.max(0.0, Math.min(100.0, hybridScore)) / 100.0)
                : 0.0;

        result.setYieldPerSegment(survivingStemCount);
        result.setSegmentPlantableFraction(segment.getPlantableAreaFraction());
        result.setEstimatedPlantCount(estimatedPlantCount);

        suitabilityResultRepository.save(result);
    }
}
