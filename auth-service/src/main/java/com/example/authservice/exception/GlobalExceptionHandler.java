package com.example.authservice.exception;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import lombok.extern.slf4j.Slf4j;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;

@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    @ExceptionHandler(OtpRateLimitedException.class)
    public ResponseEntity<Map<String, Object>> handleOtpRateLimited(OtpRateLimitedException ex) {
        return rateLimited(ex);
    }

    public static ResponseEntity<Map<String, Object>> rateLimited(OtpRateLimitedException ex) {
        var body = com.example.authservice.api.ApiErrorSupport.body(429, OtpRateLimitedException.CODE, ex.getReason());
        return ResponseEntity.status(429).header("X-Request-ID", String.valueOf(body.get("requestId")))
                .header("Retry-After", String.valueOf(ex.getRetryAfterSeconds())).body(body);
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleResponseStatus(ResponseStatusException ex, HttpServletRequest req) {
        HttpStatus status = HttpStatus.resolve(ex.getStatusCode().value());
        if (status == null) {
            status = HttpStatus.INTERNAL_SERVER_ERROR;
        }
        log.error("[GLOBAL_EXCEPTION] Request failed - method: {}, path: {}, status: {}",
                req.getMethod(), req.getRequestURI(), status.value());
        String message=status.is5xxServerError() || ex.getReason()==null || ex.getReason().isBlank()
                ? status.getReasonPhrase() : ex.getReason();
        return com.example.authservice.api.ApiErrorSupport.response(status.value(), null, message);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleGeneric(Exception ex, HttpServletRequest req) {
        HttpStatus status = HttpStatus.INTERNAL_SERVER_ERROR;
        log.error("[GLOBAL_EXCEPTION] Unhandled exception - method: {}, path: {}, errorType: {}",
            req.getMethod(), req.getRequestURI(), ex.getClass().getSimpleName());
        return com.example.authservice.api.ApiErrorSupport.response(status.value(), null, null);
    }
}
