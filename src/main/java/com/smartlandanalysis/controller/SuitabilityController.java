package com.smartlandanalysis.controller;

import com.smartlandanalysis.dto.SuitabilityHistorySummaryDTO;
import com.smartlandanalysis.dto.SuitabilityResponseDTO;
import com.smartlandanalysis.service.SuitabilityService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * SuitabilityController — reads persisted suitability analysis results.
 *
 * Note: Results are written by PlantationService (via HybridScoringEngine).
 *       These endpoints simply retrieve stored results without re-analysis.
 *
 * GET /suitability/{landPlotId}
 *   Returns all stored results for a land plot, sorted by hybridScore DESC.
 *
 * GET /suitability/{landPlotId}/plant/{plantName}
 *   Returns results filtered to a specific plant name.
 *   
 * DELETE /suitability/{landPlotId}
 *   Deletes all analysis results for a plot.
 */
@RestController
@RequestMapping("/suitability")
public class SuitabilityController {

    private final SuitabilityService suitabilityService;

    public SuitabilityController(SuitabilityService suitabilityService) {
        this.suitabilityService = suitabilityService;
    }

    @GetMapping("/{landPlotId}")
    public List<SuitabilityResponseDTO> getResults(@PathVariable Long landPlotId) {
        return suitabilityService.getResultsByLandPlot(landPlotId);
    }

    @GetMapping("/{landPlotId}/plant/{plantName}")
    public List<SuitabilityResponseDTO> getResultsByPlant(
            @PathVariable Long landPlotId,
            @PathVariable String plantName) {
        return suitabilityService.getResultsByPlant(landPlotId, plantName);
    }

    /**
     * Plot-level history summary for the dashboard/top-nav.
     *
     * GET /suitability/history
     */
    @GetMapping("/history")
    public List<SuitabilityHistorySummaryDTO> getHistory() {
        return suitabilityService.getHistorySummaries();
    }

    /**
     * Delete all analysis results for a specific land plot.
     *
     * DELETE /suitability/{landPlotId}
     * Response: 200 { "message": "All analysis results for plot X deleted." }
     */
    @DeleteMapping("/{landPlotId}")
    public ResponseEntity<Map<String, String>> deleteHistoryForPlot(
            @PathVariable Long landPlotId) {
        suitabilityService.deleteResultsByLandPlot(landPlotId);
        return ResponseEntity.ok(Map.of(
                "message", "All analysis results for plot " + landPlotId + " deleted successfully."
        ));
    }
}
