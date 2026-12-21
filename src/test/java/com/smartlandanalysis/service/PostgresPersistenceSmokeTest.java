package com.smartlandanalysis.service;

import com.smartlandanalysis.entity.LandPlot;
import com.smartlandanalysis.entity.User;
import com.smartlandanalysis.repository.LandPlotRepository;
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
class PostgresPersistenceSmokeTest {

    @Autowired
    private LandPlotRepository landPlotRepository;

    @Autowired
    private UserRepository userRepository;

    @Test
    void persistsAndRetrievesLandPlotInPostgres() {
        User user = new User();
        user.setName("Postgres Smoke");
        user.setEmail("postgres-smoke-" + System.currentTimeMillis() + "@example.com");
        user.setPassword("secret");
        user.setRole("USER");
        User savedUser = userRepository.save(user);

        LandPlot plot = new LandPlot();
        plot.setLatitude(12.9716);
        plot.setLongitude(77.5946);
        plot.setArea(5.0);
        plot.setRegionType("CIRCULAR");
        plot.setCreatedBy(savedUser);

        LandPlot savedPlot = landPlotRepository.save(plot);
        assertNotNull(savedPlot.getId());

        List<LandPlot> found = landPlotRepository.findByCreatedById(savedUser.getId());
        assertFalse(found.isEmpty());
        assertTrue(found.stream().anyMatch(p -> p.getId().equals(savedPlot.getId())));

        landPlotRepository.delete(savedPlot);
        userRepository.delete(savedUser);
    }
}
