package com.smartlandanalysis.controller;

import com.smartlandanalysis.dto.LandSegmentResponseDTO;
import com.smartlandanalysis.service.LandSegmentService;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * LandSegmentController — segment generation and retrieval.
 *
 * POST /segment/generate/{landPlotId}
 *   Triggers the full geo pipeline:
 *   LandPlot → GeoRegion → AdaptiveGridSegmentation → GeoDataService → DB
 *   Returns the list of generated segments with real geo-environmental data.
 *   Safe to call multiple times — deletes and regenerates segments each time.
 *
 * GET  /segment/{landPlotId}
 *   Returns previously generated segments without re-running the pipeline.
 */
@RestController
@RequestMapping("/segment")
public class LandSegmentController {

    private final LandSegmentService landSegmentService;

    public LandSegmentController(LandSegmentService landSegmentService) {
        this.landSegmentService = landSegmentService;
    }

    @PostMapping("/generate/{landPlotId}")
    public List<LandSegmentResponseDTO> generate(@PathVariable Long landPlotId) {
        return landSegmentService.generateSegments(landPlotId);
    }

    @GetMapping("/{landPlotId}")
    public List<LandSegmentResponseDTO> get(@PathVariable Long landPlotId) {
        return landSegmentService.getSegmentsByLandPlot(landPlotId);
    }
}
