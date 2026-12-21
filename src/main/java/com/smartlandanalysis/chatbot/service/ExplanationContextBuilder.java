package com.smartlandanalysis.chatbot.service;

import com.smartlandanalysis.entity.SuitabilityResult;
import com.smartlandanalysis.repository.SuitabilityResultRepository;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

/**
 * ExplanationContextBuilder — converts stored SuitabilityResult entities
 * into a compact, token-efficient text block injected into the narration prompt.
 *
 * Separation of concerns:
 * ─────────────────────────────────────────────────────────────────────────
 * The optional chatbot does NOT perform any analysis or scoring. All analytical
 * computation (evidential screening, survival modeling, conformal bounds,
 * feasibility evaluation, and structured rationale) runs in the Java +
 * ESCA-Restore Python service layer before narration.
 *
 * The chatbot's sole role is to:
 *   (a) Rephrase the structured engine output in conversational language
 *   (b) Answer follow-up questions using the context already computed
 *
 * Keeping narration decoupled from inference ensures numerical outputs remain
 * reproducible and unaltered by language-model generation.
 * ─────────────────────────────────────────────────────────────────────────
 */
@Component
public class ExplanationContextBuilder {

    private final SuitabilityResultRepository suitabilityResultRepository;

    public ExplanationContextBuilder(SuitabilityResultRepository suitabilityResultRepository) {
        this.suitabilityResultRepository = suitabilityResultRepository;
    }

    /**
     * Builds a concise text block summarising analysis results for a land plot.
     * Token-limited to ~800 characters to control AI API cost and keep responses focused.
     *
     * @param landPlotId  the land plot whose results to summarise
     * @param plantName   optional — if supplied, only results for that plant are included
     * @return            formatted context string for prompt injection
     */
    public String buildContext(Long landPlotId, String plantName) {
        List<SuitabilityResult> results;

        if (plantName != null && !plantName.isBlank()) {
            results = suitabilityResultRepository
                    .findBySegmentLandPlotIdAndPlantName(landPlotId, plantName);
        } else {
            results = suitabilityResultRepository
                    .findByLandPlotIdOrderByScore(landPlotId);
        }

        if (results.isEmpty()) {
            return "No analysis results found for this land plot yet.";
        }

        // Aggregate stats
        long total      = results.size();
        long feasible   = results.stream().filter(SuitabilityResult::isEconomicallyFeasible).count();
        long infeasible = total - feasible;

        double avgHybrid = results.stream()
                .mapToDouble(SuitabilityResult::getHybridScore)
                .average().orElse(0);

        double maxHybrid = results.stream()
                .mapToDouble(SuitabilityResult::getHybridScore)
                .max().orElse(0);

        double minHybrid = results.stream()
                .mapToDouble(SuitabilityResult::getHybridScore)
                .min().orElse(0);

        // Collect infeasible reasons (deduplicated, max 3)
        List<String> infeasibleReasons = results.stream()
                .filter(r -> !r.isEconomicallyFeasible() && r.getInfeasibilityReason() != null)
                .map(SuitabilityResult::getInfeasibilityReason)
                .distinct()
                .limit(3)
                .collect(Collectors.toList());

        // Collect distinct plant names analysed
        List<String> plantNames = results.stream()
                .map(SuitabilityResult::getPlantName)
                .distinct()
                .limit(5)
                .collect(Collectors.toList());

        // Best scoring plant (if multi-plant context)
        String bestPlant = results.stream()
                .collect(Collectors.groupingBy(
                        SuitabilityResult::getPlantName,
                        Collectors.averagingDouble(SuitabilityResult::getHybridScore)))
                .entrySet().stream()
                .max(java.util.Map.Entry.comparingByValue())
                .map(java.util.Map.Entry::getKey)
                .orElse("N/A");

        StringBuilder sb = new StringBuilder();
        sb.append("=== LAND ANALYSIS CONTEXT ===\n");
        sb.append("Land Plot ID   : ").append(landPlotId).append("\n");
        sb.append("Plants Analysed: ").append(String.join(", ", plantNames)).append("\n");
        sb.append("Total Segments : ").append(total).append("\n");
        sb.append("Feasible       : ").append(feasible).append(" / ").append(total).append("\n");
        sb.append("Infeasible     : ").append(infeasible).append("\n");
        sb.append("Avg Score      : ").append(String.format("%.1f", avgHybrid)).append("/100\n");
        sb.append("Score Range    : ").append(String.format("%.1f", minHybrid))
          .append("–").append(String.format("%.1f", maxHybrid)).append("/100\n");
        sb.append("Best Plant     : ").append(bestPlant).append("\n");

        if (!infeasibleReasons.isEmpty()) {
            sb.append("Infeasibility  : ").append(String.join("; ", infeasibleReasons)).append("\n");
        }

        sb.append("=== END CONTEXT ===");
        return sb.toString();
    }

    /**
     * Builds a brief no-data message when no landPlotId is provided.
     */
    public String buildGenericContext() {
        return "No specific land plot context provided. " +
               "Responding based on general plantation knowledge.";
    }
}
