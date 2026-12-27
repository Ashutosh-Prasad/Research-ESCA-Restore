package com.smartlandanalysis.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.Customizer;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

/**
 * SecurityConfig — Spring Security 6 configuration.
 *
 * All endpoints are open for REST API access during development and
 * academic demonstration. CSRF is disabled for stateless REST usage.
 *
 * A no-op UserDetailsService bean is declared to prevent Spring Boot
 * auto-configuration from generating a random password on startup
 * (which would block all requests until copied from the console log).
 *
 * Production upgrade path:
 *   - Implement JWT-based stateless authentication
 *   - Replace permitAll() with role-based access rules
 *   - Enable HTTPS enforcement
 */
@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .cors(Customizer.withDefaults())
            .csrf(AbstractHttpConfigurer::disable)
            .authorizeHttpRequests(auth -> auth
                .anyRequest().permitAll()
            );
        return http.build();
    }

    /**
     * Provides a no-op in-memory UserDetailsService so Spring Security
     * does not auto-generate a random password and block the API.
     * Our own authentication logic lives in AuthService.
     */
    @Bean
    public UserDetailsService userDetailsService() {
        // Empty manager — actual auth handled by AuthService / BCrypt
        return new InMemoryUserDetailsManager();
    }
}
