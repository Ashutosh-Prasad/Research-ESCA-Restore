package com.smartlandanalysis;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Smart Land Analysis & Plantation Optimization System
 *
 * Entry point for the Spring Boot application.
 *
 * Startup checklist:
 *   1. PostgreSQL running on localhost:5432 with database 'smart_land_db'
 *   2. Python Flask ML service running on localhost:5000
 *      (cd ml && python app.py)
 *   3. application.properties configured with correct DB credentials
 *
 * Optional:
 *   Set geo.use-real-apis=true in application.properties to enable
 *   live calls to Open-Elevation, Open-Meteo, SoilGrids, NASA POWER, and Overpass.
 *   Setting false is reserved strictly for offline deterministic test runs.
 */
@SpringBootApplication
public class SmartLandAnalysisApplication {

    public static void main(String[] args) {
        SpringApplication.run(SmartLandAnalysisApplication.class, args);
    }
}
