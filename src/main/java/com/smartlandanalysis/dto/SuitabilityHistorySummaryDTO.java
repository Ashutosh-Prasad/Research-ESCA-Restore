package com.smartlandanalysis.dto;

import java.time.LocalDateTime;

public record SuitabilityHistorySummaryDTO(
        Long landPlotId,
        LocalDateTime lastAnalysedAt,
        long resultCount,
        long plantCount
) {}

