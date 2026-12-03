package com.example.transportservice.security;

import com.example.transportservice.web.ApiException;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.UUID;

/** The signed-in user, taken only from the verified token. */
public record Actor(UUID id, String role) {

    public static final String OPERATOR_ROLE = "TRANSPORT_OPERATOR";

    /** Null for anonymous callers and for service tokens, whose subject is not a user id. */
    public static Actor optional(Jwt jwt) {
        if (jwt == null || jwt.getSubject() == null) return null;
        try {
            return new Actor(UUID.fromString(jwt.getSubject()), jwt.getClaimAsString("role"));
        } catch (IllegalArgumentException notAUserSubject) {
            return null;
        }
    }

    public static Actor require(Jwt jwt) {
        Actor actor = optional(jwt);
        if (actor == null) throw jwt == null ? ApiException.unauthorized() : ApiException.forbidden();
        return actor;
    }

    public static Actor requireOperator(Jwt jwt) {
        Actor actor = require(jwt);
        if (!actor.admin() && !actor.operator()) throw ApiException.forbidden();
        return actor;
    }

    public boolean admin() {
        return "ADMIN".equals(role);
    }

    public boolean operator() {
        return OPERATOR_ROLE.equals(role);
    }

    public void requireOwnerOrAdmin(UUID ownerId) {
        if (!admin() && !id.equals(ownerId)) throw ApiException.forbidden();
    }
}
