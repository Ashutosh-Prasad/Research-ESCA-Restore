package com.smartlandanalysis.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

/**
 * HealthController provides a simple root endpoint for the backend.
 *
 * This avoids returning HTTP 500 on "/" when the React frontend build
 * is not present in the backend static resources.
 */
@RestController
@RequestMapping("/")
public class HealthController {

    @GetMapping
    public ResponseEntity<Map<String, Object>> getRootHealth() {
        return ResponseEntity.ok(Map.of(
                "application", "Smart Land Analysis API",
                "status", "running",
                "timestamp", Instant.now().toString()
        ));
    }
}
