package com.smartlandanalysis.controller;

import com.smartlandanalysis.dto.LandPlotResponseDTO;
import com.smartlandanalysis.entity.LandPlot;
import com.smartlandanalysis.service.LandPlotService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * LandPlotController — CRUD endpoints for land plot management.
 *
 * POST   /land/create/{userId}           → create a new land plot
 * GET    /land/user/{userId}             → list all plots for a user
 * GET    /land/{landPlotId}              → single plot by ID
 * DELETE /land/{landPlotId}/{userId}     → delete plot + its segments + results
 */
@RestController
@RequestMapping("/land")
public class LandPlotController {

    private final LandPlotService landPlotService;

    public LandPlotController(LandPlotService landPlotService) {
        this.landPlotService = landPlotService;
    }

    @PostMapping("/create/{userId}")
    public ResponseEntity<LandPlotResponseDTO> createLandPlot(
            @PathVariable Long userId,
            @RequestBody LandPlot landPlot) {
        return ResponseEntity.ok(landPlotService.createLandPlot(userId, landPlot));
    }

    @GetMapping("/user/{userId}")
    public ResponseEntity<List<LandPlotResponseDTO>> getUserLandPlots(
            @PathVariable Long userId) {
        return ResponseEntity.ok(landPlotService.getLandPlotsByUser(userId));
    }

    @GetMapping("/{landPlotId}")
    public ResponseEntity<LandPlotResponseDTO> getLandPlot(
            @PathVariable Long landPlotId) {
        return ResponseEntity.ok(landPlotService.getLandPlotById(landPlotId));
    }

    // ── Step 2: Delete land plot ──────────────────────────────────────────────
    /**
     * Deletes a land plot and all its associated segments and suitability results.
     * The userId path variable is used for ownership verification.
     *
     * DELETE /land/{landPlotId}/{userId}
     * Response: 200 { "message": "Plot #1 deleted successfully." }
     */
    @DeleteMapping("/{landPlotId}/{userId}")
    public ResponseEntity<Map<String, String>> deleteLandPlot(
            @PathVariable Long landPlotId,
            @PathVariable Long userId) {
        landPlotService.deleteLandPlot(landPlotId, userId);
        return ResponseEntity.ok(Map.of(
                "message", "Plot #" + landPlotId + " deleted successfully."
        ));
    }
    // ─────────────────────────────────────────────────────────────────────────
}
