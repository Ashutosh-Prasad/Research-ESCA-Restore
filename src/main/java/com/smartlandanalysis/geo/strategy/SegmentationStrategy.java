package com.smartlandanalysis.geo.strategy;

import com.smartlandanalysis.geo.model.GeoCoordinate;
import com.smartlandanalysis.geo.model.GeoRegion;

import java.util.List;

/**
 * Strategy interface for land segmentation algorithms.
 *
 * Modular design:
 *   This interface decouples parcel discretization from downstream EO
 *   screening and survival inference, allowing uniform grids, adaptive
 *   density grids, or watershed polygons to be swapped without modifying
 *   the analysis pipeline.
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
