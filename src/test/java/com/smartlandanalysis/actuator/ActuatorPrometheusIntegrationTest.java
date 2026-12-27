package com.smartlandanalysis.actuator;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
public class ActuatorPrometheusIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void prometheusEndpointExposed() {
        var resp = restTemplate.getForEntity("/actuator", String.class);
        assertThat(resp.getStatusCode().is2xxSuccessful()).isTrue();
        String body = resp.getBody();
        assertThat(body).isNotNull();
        assertThat(body.contains("prometheus") || body.contains("metrics")).isTrue();
    }
}
