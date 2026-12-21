// =======================
// CustomException.java
// =======================
package com.smartlandanalysis.exception;

/**
 * Domain-level exception for all application-specific error conditions.
 * Caught by GlobalExceptionHandler and serialised into a structured
 * JSON error response with HTTP 400.
 */
public class CustomException extends RuntimeException {

    public CustomException(String message) {
        super(message);
    }

    public CustomException(String message, Throwable cause) {
        super(message, cause);
    }
}
