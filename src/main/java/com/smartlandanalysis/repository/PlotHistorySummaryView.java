package com.smartlandanalysis.repository;

import java.time.LocalDateTime;

/**
 * Projection for plot-level suitability history.
 */
public interface PlotHistorySummaryView {
    Long getLandPlotId();
    LocalDateTime getLastAnalysedAt();
    Long getResultCount();
    Long getPlantCount();
}

