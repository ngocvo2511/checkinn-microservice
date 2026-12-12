package com.example.tourservice.config;

import com.example.tourservice.security.RevenueServiceTokenVerifier;
import com.example.tourservice.web.dto.ErrorResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Runs before bearer-token authentication so a service token never reaches the user revocation lookup. */
public class RevenueReportAuthFilter extends OncePerRequestFilter {

    private final RevenueServiceTokenVerifier verifier;
    private final ObjectMapper objectMapper;

    public RevenueReportAuthFilter(RevenueServiceTokenVerifier verifier, ObjectMapper objectMapper) {
        this.verifier = verifier;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/internal/reports/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        switch (verifier.verify(request.getHeader("Authorization"))) {
            case ACCEPTED -> chain.doFilter(request, response);
            case UNAUTHENTICATED -> reject(response, HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "A valid service token is required");
            case FORBIDDEN -> reject(response, HttpStatus.FORBIDDEN, "FORBIDDEN", "Only revenue-service may read sales reports");
        }
    }

    private void reject(HttpServletResponse response, HttpStatus status, String code, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(), new ErrorResponse(status.value(), code, message, null));
    }
}
