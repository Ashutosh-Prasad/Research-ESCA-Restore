package com.smartlandanalysis.repository;

import com.smartlandanalysis.entity.SuitabilityResult;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

public interface SuitabilityResultRepository extends JpaRepository<SuitabilityResult, Long> {

    List<SuitabilityResult> findBySegmentId(Long segmentId);

    List<SuitabilityResult> findBySegmentLandPlotId(Long landPlotId);

    List<SuitabilityResult> findBySegmentLandPlotIdAndPlantName(Long landPlotId, String plantName);

    @Query("SELECT r FROM SuitabilityResult r WHERE r.segment.landPlot.id = :plotId " +
           "ORDER BY r.hybridScore DESC")
    List<SuitabilityResult> findByLandPlotIdOrderByScore(@Param("plotId") Long landPlotId);

    @Query("""
           SELECT
             r.segment.landPlot.id as landPlotId,
             MAX(r.analysedAt)     as lastAnalysedAt,
             COUNT(r)             as resultCount,
             COUNT(DISTINCT r.plantName) as plantCount
           FROM SuitabilityResult r
           GROUP BY r.segment.landPlot.id
           ORDER BY MAX(r.analysedAt) DESC
           """)
    List<PlotHistorySummaryView> fetchHistorySummaries();

    Optional<SuitabilityResult> findBySegmentIdAndPlantName(Long segmentId, String plantName);

    void deleteBySegmentLandPlotId(Long landPlotId);

    /**
     * Delete all suitability results for a specific land plot via segment relationship.
     */
    @Modifying
    @Transactional
    @Query("DELETE FROM SuitabilityResult r WHERE r.segment.landPlot.id = :landPlotId")
    void deleteByLandPlotId(@Param("landPlotId") Long landPlotId);
}
