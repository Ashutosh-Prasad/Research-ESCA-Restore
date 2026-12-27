package com.smartlandanalysis.service;

import com.smartlandanalysis.entity.LandPlot;
import com.smartlandanalysis.entity.LandSegment;
import com.smartlandanalysis.entity.SuitabilityResult;
import com.smartlandanalysis.entity.User;
import com.smartlandanalysis.repository.LandPlotRepository;
import com.smartlandanalysis.repository.LandSegmentRepository;
import com.smartlandanalysis.repository.SuitabilityResultRepository;
import com.smartlandanalysis.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:postgresql://localhost:5432/smart_land_db",
        "spring.datasource.username=postgres",
        "spring.datasource.password=postgres",
        "spring.datasource.driver-class-name=org.postgresql.Driver",
        "spring.jpa.hibernate.ddl-auto=update",
        "spring.jpa.database-platform=org.hibernate.dialect.PostgreSQLDialect",
        "spring.jpa.properties.hibernate.jdbc.time_zone=UTC",
        "spring.h2.console.enabled=false"
})
class PostgresScanHistorySmokeTest {

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private LandPlotRepository landPlotRepository;

    @Autowired
    private LandSegmentRepository landSegmentRepository;

    @Autowired
    private SuitabilityResultRepository suitabilityResultRepository;

    @Test
    void persistsAndRetrievesLandPlotAndSuitabilityHistoryInPostgres() {
        User user = new User();
        user.setName("History Smoke");
        user.setEmail("history-smoke-" + System.currentTimeMillis() + "@example.com");
        user.setPassword("secret");
        user.setRole("USER");
        user = userRepository.save(user);

        LandPlot plot = new LandPlot();
        plot.setLatitude(12.9716);
        plot.setLongitude(77.5946);
        plot.setArea(2.5);
        plot.setRegionType("CIRCULAR");
        plot.setCreatedBy(user);
        plot = landPlotRepository.save(plot);

        LandSegment segment = new LandSegment();
        segment.setSegmentIndex(0);
        segment.setSegmentLat(12.9716);
        segment.setSegmentLng(77.5946);
        segment.setDataConfidence(0.9);
        segment.setSurfaceType("FARMLAND");
        segment.setDataOrigin("REAL");
        segment.setPlantableProbability(0.82);
        segment.setPlantableAreaFraction(0.82);
        segment.setLandPlot(plot);
        segment = landSegmentRepository.save(segment);

        SuitabilityResult result = new SuitabilityResult();
        result.setSegment(segment);
        result.setPlantName("mango");
        result.setRuleScore(80.0);
        result.setMlScore(70.0);
        result.setHybridScore(76.0);
        result.setClusterId(1);
        result.setEconomicallyFeasible(true);
        result.setAnalysedAt(java.time.LocalDateTime.now());
        suitabilityResultRepository.save(result);

        Long plotId = plot.getId();
        List<SuitabilityResult> byPlot = suitabilityResultRepository.findByLandPlotIdOrderByScore(plotId);
        assertFalse(byPlot.isEmpty());
        assertEquals("mango", byPlot.get(0).getPlantName());

        var history = suitabilityResultRepository.fetchHistorySummaries();
        assertTrue(history.stream().anyMatch(h -> h.getLandPlotId().equals(plotId)));

        suitabilityResultRepository.delete(result);
        landSegmentRepository.delete(segment);
        landPlotRepository.delete(plot);
        userRepository.delete(user);
    }
}
