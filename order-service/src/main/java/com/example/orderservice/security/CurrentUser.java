package com.example.orderservice.security;

import com.example.orderservice.web.ApiException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.UUID;

/**
 * The signed-in user, taken only from the verified JWT ({@code sub} = user id, claim {@code role}). Headers such as
 * x-user-id and body fields never identify the caller.
 */
public record CurrentUser(UUID id, String role) {

    public static final String ADMIN_ROLE = "ADMIN";

    /** Null for anonymous callers and for service tokens, whose subject is not a user id. */
    public static CurrentUser optional(Jwt jwt) {
        if (jwt == null || jwt.getSubject() == null) return null;
        try {
            return new CurrentUser(UUID.fromString(jwt.getSubject()), jwt.getClaimAsString("role"));
        } catch (IllegalArgumentException notAUserSubject) {
            return null;
        }
    }

    public static CurrentUser optional(Authentication authentication) {
        return authentication instanceof JwtAuthenticationToken token ? optional(token.getToken()) : null;
    }

    public static CurrentUser require(Jwt jwt) {
        CurrentUser user = optional(jwt);
        if (user == null) throw jwt == null ? ApiException.unauthorized() : ApiException.forbidden();
        return user;
    }

    public static CurrentUser require() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        CurrentUser user = optional(authentication);
        if (user == null) {
            throw authentication instanceof JwtAuthenticationToken ? ApiException.forbidden() : ApiException.unauthorized();
        }
        return user;
    }

    public boolean admin() {
        return ADMIN_ROLE.equals(role);
    }
}
