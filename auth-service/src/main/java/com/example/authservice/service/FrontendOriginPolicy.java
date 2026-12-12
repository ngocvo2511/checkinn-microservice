package com.example.authservice.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * SameSite=Strict does not stop requests from sibling subdomains, so cookie-authenticated endpoints also
 * require an exact, configured Origin.
 */
@Component
public class FrontendOriginPolicy {

    private final Set<String> allowed;

    public FrontendOriginPolicy(
            @Value("${app.frontend-origins:http://localhost:3000,http://127.0.0.1:3000}") List<String> origins) {
        this.allowed = origins.stream().map(FrontendOriginPolicy::normalize)
                .filter(origin -> !origin.isEmpty()).collect(Collectors.toUnmodifiableSet());
        if (allowed.isEmpty()) {
            throw new IllegalStateException("app.frontend-origins must list at least one origin");
        }
    }

    public boolean allows(String origin) {
        return origin != null && allowed.contains(normalize(origin));
    }

    private static String normalize(String origin) {
        String trimmed = origin.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }
}
