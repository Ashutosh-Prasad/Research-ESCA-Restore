package com.smartlandanalysis.service;

import java.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.Map;

/**
 * JwtUtil — Simple JWT token generation and validation without external dependencies.
 * Uses Base64 encoding and HMAC-SHA256 for signature verification.
 */
public class JwtUtil {

    // Load signing secret from environment/property; generate an ephemeral 256-bit key if unset (zero hardcoded secrets)
    private static final String SECRET_KEY = resolveSecretKey();
    private static final long TOKEN_EXPIRY_MINUTES = 10;  // 10 minutes default
    private static final ObjectMapper objectMapper = new ObjectMapper();

    private static String resolveSecretKey() {
        String envKey = System.getenv("JWT_SECRET");
        if (envKey != null && !envKey.isBlank()) {
            return envKey.trim();
        }
        String propKey = System.getProperty("jwt.secret");
        if (propKey != null && !propKey.isBlank()) {
            return propKey.trim();
        }
        byte[] randomBytes = new byte[32];
        new java.security.SecureRandom().nextBytes(randomBytes);
        return Base64.getEncoder().encodeToString(randomBytes);
    }

    /**
     * Generate a JWT token for a user.
     * Format: header.payload.signature (Base64 encoded)
     */
    public static String generateToken(Long userId, String email) {
        try {
            long now = System.currentTimeMillis();
            long expiryTime = now + (TOKEN_EXPIRY_MINUTES * 60 * 1000);

            // Header
            Map<String, Object> header = new HashMap<>();
            header.put("alg", "HS256");
            header.put("typ", "JWT");
            String headerJson = objectMapper.writeValueAsString(header);
            String encodedHeader = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(headerJson.getBytes(StandardCharsets.UTF_8));

            // Payload (claims)
            Map<String, Object> payload = new HashMap<>();
            payload.put("userId", userId);
            payload.put("email", email);
            payload.put("iat", now / 1000);  // issued at (seconds)
            payload.put("exp", expiryTime / 1000);  // expiry (seconds)
            String payloadJson = objectMapper.writeValueAsString(payload);
            String encodedPayload = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));

            // Signature
            String signatureInput = encodedHeader + "." + encodedPayload;
            String signature = hmacSha256(signatureInput, SECRET_KEY);
            String encodedSignature = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(signature.getBytes(StandardCharsets.UTF_8));

            return signatureInput + "." + encodedSignature;
        } catch (Exception e) {
            throw new RuntimeException("Failed to generate JWT token", e);
        }
    }

    /**
     * Validate and decode a JWT token.
     * Returns the payload (claims) if valid, or null if invalid/expired.
     */
    public static Map<String, Object> validateToken(String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3) return null;

            String encodedHeader = parts[0];
            String encodedPayload = parts[1];
            String encodedSignature = parts[2];

            // Verify signature
            String signatureInput = encodedHeader + "." + encodedPayload;
            String expectedSignature = hmacSha256(signatureInput, SECRET_KEY);
            String providedSignature = new String(Base64.getUrlDecoder().decode(encodedSignature), StandardCharsets.UTF_8);

            if (!expectedSignature.equals(providedSignature)) {
                return null;  // Signature mismatch
            }

            // Decode payload
            String payloadJson = new String(Base64.getUrlDecoder().decode(encodedPayload), StandardCharsets.UTF_8);
            Map<String, Object> payload = objectMapper.readValue(payloadJson, Map.class);

            // Check expiry
            long exp = ((Number) payload.get("exp")).longValue() * 1000;
            if (exp < System.currentTimeMillis()) {
                return null;  // Token expired
            }

            return payload;
        } catch (Exception e) {
            return null;  // Invalid token
        }
    }

    /**
     * Extract user ID from token.
     */
    public static Long extractUserId(String token) {
        Map<String, Object> claims = validateToken(token);
        if (claims == null) return null;
        Object userIdObj = claims.get("userId");
        if (userIdObj instanceof Number) {
            return ((Number) userIdObj).longValue();
        }
        return null;
    }

    /**
     * Simple HMAC-SHA256 implementation.
     */
    private static String hmacSha256(String data, String key) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            javax.crypto.spec.SecretKeySpec secretKeySpec = new javax.crypto.spec.SecretKeySpec(
                    key.getBytes(StandardCharsets.UTF_8),
                    0,
                    key.getBytes(StandardCharsets.UTF_8).length,
                    "HmacSHA256"
            );
            mac.init(secretKeySpec);
            byte[] hmacBytes = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return new String(hmacBytes, StandardCharsets.ISO_8859_1);
        } catch (Exception e) {
            throw new RuntimeException("HMAC-SHA256 operation failed", e);
        }
    }
}
