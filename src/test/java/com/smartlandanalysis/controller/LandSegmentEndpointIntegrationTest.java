package com.smartlandanalysis.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LandSegmentEndpointIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void generateEndpointProducesPersistedSegmentsThatAreRetrievable() {
        String email = "segmentflow_" + System.nanoTime() + "@example.com";

        Map<String, Object> registerBody = Map.of(
                "name", "Flow Check",
                "email", email,
                "password", "pw12345"
        );
        var registerResponse = restTemplate.postForEntity(
                "/auth/register",
                registerBody,
                Map.class
        );
        assertThat(registerResponse.getStatusCode().is2xxSuccessful()).isTrue();
        Long userId = ((Number) registerResponse.getBody().get("id")).longValue();

        Map<String, Object> plotBody = Map.of(
                "latitude", 12.9716,
                "longitude", 77.5946,
                "area", 1.0,
                "regionType", "CIRCULAR"
        );
        var plotResponse = restTemplate.postForEntity(
                "/land/create/" + userId,
                plotBody,
                Map.class
        );
        assertThat(plotResponse.getStatusCode().is2xxSuccessful()).isTrue();
        Long plotId = ((Number) plotResponse.getBody().get("id")).longValue();

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        HttpEntity<?> emptyBody = new HttpEntity<>(headers);

        var generateResponse = restTemplate.exchange(
                "/segment/generate/" + plotId,
                HttpMethod.POST,
                emptyBody,
                List.class
        );
        assertThat(generateResponse.getStatusCode().is2xxSuccessful()).isTrue();
        List<?> generated = generateResponse.getBody();
        assertThat(generated).isNotNull();
        assertThat(generated).isNotEmpty();

        var fetchedResponse = restTemplate.exchange(
                "/segment/" + plotId,
                HttpMethod.GET,
                null,
                List.class
        );
        assertThat(fetchedResponse.getStatusCode().is2xxSuccessful()).isTrue();
        List<?> retrieved = fetchedResponse.getBody();
        assertThat(retrieved).isNotNull();
        assertThat(retrieved).hasSize(generated.size());

        Map<?, ?> first = (Map<?, ?>) generated.get(0);
        assertThat(first.get("recommendationBlocked")).isEqualTo(true);
        assertThat(first.get("dataOrigin")).isEqualTo("MOCK");
        assertThat(first.get("plantableAreaFraction")).isEqualTo(0.0);
    }
}
