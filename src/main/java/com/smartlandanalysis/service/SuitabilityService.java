package com.smartlandanalysis.service;

import com.smartlandanalysis.dto.SuitabilityResponseDTO;
import com.smartlandanalysis.dto.SuitabilityHistorySummaryDTO;
import com.smartlandanalysis.entity.SuitabilityResult;
import com.smartlandanalysis.repository.PlotHistorySummaryView;
import com.smartlandanalysis.repository.SuitabilityResultRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

/**
 * SuitabilityService — retrieves persisted suitability analysis results.
 *
 * The actual scoring is performed by PlantationService and stored in the
 * SuitabilityResult table.  This service simply reads and presents those
 * results so the frontend can display them without re-running the analysis.
 *
 * Endpoints served:
 *   GET /suitability/{landPlotId}             → all results for a plot
 *   GET /suitability/{landPlotId}/{plantName} → results filtered by plant
 */
@Service
public class SuitabilityService {

    private final SuitabilityResultRepository suitabilityResultRepository;

    public SuitabilityService(SuitabilityResultRepository suitabilityResultRepository) {
        this.suitabilityResultRepository = suitabilityResultRepository;
    }

    /**
     * Returns all persisted suitability results for a land plot,
     * ordered by score descending.
     */
    public List<SuitabilityResponseDTO> getResultsByLandPlot(Long landPlotId) {
        List<SuitabilityResult> results =
                suitabilityResultRepository.findByLandPlotIdOrderByScore(landPlotId);

        return results.stream().map(this::mapToDTO).collect(Collectors.toList());
    }

    /**
     * Returns persisted suitability results for a specific plant on a land plot.
     */
    public List<SuitabilityResponseDTO> getResultsByPlant(Long landPlotId, String plantName) {
        List<SuitabilityResult> results =
                suitabilityResultRepository.findBySegmentLandPlotIdAndPlantName(
                        landPlotId, plantName);

        return results.stream().map(this::mapToDTO).collect(Collectors.toList());
    }

    /**
     * Returns plot-level history summary, sorted by most recent analysis first.
     */
    public List<SuitabilityHistorySummaryDTO> getHistorySummaries() {
        List<PlotHistorySummaryView> rows = suitabilityResultRepository.fetchHistorySummaries();
        return rows.stream()
                .map(r -> new SuitabilityHistorySummaryDTO(
                        r.getLandPlotId(),
                        r.getLastAnalysedAt(),
                        r.getResultCount() == null ? 0 : r.getResultCount(),
                        r.getPlantCount() == null ? 0 : r.getPlantCount()
                ))
                .collect(Collectors.toList());
    }

    /**
     * Deletes all suitability results for a land plot.
     * Called when the user wants to clear analysis history for a plot.
     */
    public void deleteResultsByLandPlot(Long landPlotId) {
        suitabilityResultRepository.deleteByLandPlotId(landPlotId);
    }

    // ─── Mapping ──────────────────────────────────────────────────────────────

    private SuitabilityResponseDTO mapToDTO(SuitabilityResult r) {
        return new SuitabilityResponseDTO(
                r.getId(),
                r.getSegment().getId(),
                r.getSegment().getSegmentIndex(),
                r.getPlantName(),
                r.getRuleScore(),
                r.getMlScore(),
                r.getHybridScore(),
                r.getClusterId(),
                r.isEconomicallyFeasible(),
                r.getInfeasibilityReason(),
                r.getAnalysedAt()
        );
    }
}
