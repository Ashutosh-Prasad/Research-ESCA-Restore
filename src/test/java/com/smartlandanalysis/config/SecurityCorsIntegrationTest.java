package com.smartlandanalysis.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(SecurityCorsIntegrationTest.TestCorsController.class)
@Import({SecurityConfig.class, CorsConfig.class})
@AutoConfigureMockMvc(addFilters = true)
class SecurityCorsIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void preflightRequestUsesConfiguredCorsPolicy() throws Exception {
        mockMvc.perform(options("/test-cors")
                        .header("Origin", "http://localhost:3000")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:3000"));
    }

    @RestController
    @RequestMapping("/test-cors")
    static class TestCorsController {

        @PostMapping
        ResponseEntity<Void> create() {
            return ResponseEntity.ok().build();
        }
    }
}
