package com.smartlandanalysis.repository;

import com.smartlandanalysis.entity.LandPlot;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface LandPlotRepository extends JpaRepository<LandPlot, Long> {
    List<LandPlot> findByCreatedById(Long userId);
}
