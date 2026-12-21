package com.smartlandanalysis.geo.strategy;

import com.smartlandanalysis.geo.model.GeoCoordinate;
import com.smartlandanalysis.geo.model.GeoRegion;

import java.util.List;

/**
 * Strategy interface for land segmentation algorithms.
 *
 * Patent relevance:
 *   The system does not hard-code a single segmentation approach.
 *   Instead, this interface allows multiple segmentation strategies to be
 *   plugged in — e.g., uniform grid, adaptive density grid, Voronoi
 *   tessellation, or watershed-based segmentation — without changing
 *   the upstream analysis pipeline.
 *
 *   The current release ships AdaptiveGridSegmentation as the default.
 */
public interface SegmentationStrategy {

    /**
     * Compute the centre-point coordinates of all segments for a given region.
     *
     * @param region  the geographic region to segment
     * @return        ordered list of segment centre-point coordinates
     */
    List<GeoCoordinate> segment(GeoRegion region);

    /**
     * Human-readable name used in logs and explainability output.
     */
    String strategyName();
}
