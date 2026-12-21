package com.smartlandanalysis.repository;

import com.smartlandanalysis.entity.LandSegment;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

public interface LandSegmentRepository extends JpaRepository<LandSegment, Long> {
    List<LandSegment> findByLandPlotId(Long landPlotId);

    List<LandSegment> findByLandPlotIdAndActiveTrue(Long landPlotId);

    void deleteByLandPlotId(Long landPlotId);

    @Query("SELECT COALESCE(MAX(s.generation), 0) FROM LandSegment s WHERE s.landPlot.id = :plotId")
    int findMaxGeneration(@Param("plotId") Long landPlotId);

    @Modifying
    @Transactional
    @Query("UPDATE LandSegment s SET s.active = false WHERE s.landPlot.id = :plotId")
    int deactivateByLandPlotId(@Param("plotId") Long landPlotId);
}
