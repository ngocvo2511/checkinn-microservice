package com.example.authservice.service;

import com.checkinn.user.grpc.UserResponse;
import com.example.authservice.dto.AuthResponseDto;
import io.grpc.StatusRuntimeException;
import io.jsonwebtoken.JwtException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.EnumMap;
import java.util.Map;

/** Cookie-based session renewal and logout. Neither refresh tokens nor their hashes are ever logged. */
@Service
public class SessionService {

    public enum RefreshOutcome {
        SUCCESS, GRACE, MISSING, INVALID, REUSED, USER_INACTIVE, GENERATION_CHANGED, ORIGIN_REJECTED, UNAVAILABLE;

        String tag() {
            return name().toLowerCase();
        }
    }

    private static final Logger logger = LoggerFactory.getLogger(SessionService.class);
    private static final String SESSION_ENDED = "Session expired, please sign in again";

    private final RefreshTokenStore store;
    private final UserGrpcClient users;
    private final JwtService jwt;
    private final TokenRevocationService revocations;
    private final FrontendOriginPolicy origins;
    private final Map<RefreshOutcome, Counter> refreshCounters = new EnumMap<>(RefreshOutcome.class);

    public SessionService(RefreshTokenStore store, UserGrpcClient users, JwtService jwt,
                          TokenRevocationService revocations, FrontendOriginPolicy origins, MeterRegistry meters) {
        this.store = store;
        this.users = users;
        this.jwt = jwt;
        this.revocations = revocations;
        this.origins = origins;
        for (RefreshOutcome outcome : RefreshOutcome.values()) {
            refreshCounters.put(outcome, Counter.builder("auth.refresh").tag("outcome", outcome.tag())
                    .description("Refresh attempts by outcome").register(meters));
        }
    }

    /**
     * The account is re-checked before the rotation runs, so a user-service or Redis failure leaves the
     * presented token usable for a retry.
     */
    public AuthenticatedSession refresh(String origin, String refreshToken) {
        if (!origins.allows(origin)) throw reject(RefreshOutcome.ORIGIN_REJECTED);
        if (refreshToken == null || refreshToken.isBlank()) throw reject(RefreshOutcome.MISSING);
        try {
            RefreshTokenStore.Outcome presented = store.inspect(refreshToken);
            switch (presented.status()) {
                case VALID, GRACE -> { }
                case REUSED -> throw reject(RefreshOutcome.REUSED);
                default -> throw reject(RefreshOutcome.INVALID);
            }
            RefreshTokenStore.Session session = presented.session();
            UserResponse user = currentUser(session);
            String generation = revocations.currentGeneration(session.userId());
            if (!generation.equals(session.sessionGeneration() == null ? "" : session.sessionGeneration())) {
                store.revokeFamily(session.familyId());
                throw reject(RefreshOutcome.GENERATION_CHANGED);
            }
            if (presented.status() == RefreshTokenStore.Status.GRACE) {
                return accepted(RefreshOutcome.GRACE, user, presented);
            }
            String accessToken = jwt.generateToken(session.userId(), user.getRole(), generation);
            RefreshTokenStore.Outcome rotated = store.rotate(refreshToken, accessToken);
            return switch (rotated.status()) {
                case ROTATED -> accepted(RefreshOutcome.SUCCESS, user, rotated);
                case GRACE -> accepted(RefreshOutcome.GRACE, user, rotated);
                case REUSED -> throw reject(RefreshOutcome.REUSED);
                default -> throw reject(RefreshOutcome.INVALID);
            };
        } catch (SessionStoreUnavailableException error) {
            throw reject(RefreshOutcome.UNAVAILABLE);
        }
    }

    /**
     * Succeeds without a usable access token: the refresh family is what keeps the browser signed in, so it is
     * ended whenever the cookie names one.
     */
    public void logout(String origin, String authorization, String refreshToken) {
        if (!origins.allows(origin)) {
            throw new SessionRejectedException(HttpStatus.FORBIDDEN, "Origin not allowed", false);
        }
        try {
            revokeAccessToken(authorization);
            if (refreshToken != null && !refreshToken.isBlank()) {
                RefreshTokenStore.Session session = store.inspect(refreshToken).session();
                if (session != null) store.revokeFamily(session.familyId());
            }
        } catch (SessionStoreUnavailableException error) {
            logger.error("[LOGOUT] Session store unavailable");
            throw new SessionRejectedException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Logout is temporarily unavailable because session storage cannot be reached", true);
        }
    }

    private void revokeAccessToken(String authorization) {
        if (authorization == null || !authorization.startsWith("Bearer ")) return;
        String token = authorization.substring(7);
        Date expiresAt;
        try {
            expiresAt = jwt.extractExpiration(token);
        } catch (JwtException | IllegalArgumentException error) {
            return;
        }
        try {
            revocations.revoke(token, expiresAt);
        } catch (RuntimeException error) {
            throw new SessionStoreUnavailableException();
        }
    }

    private UserResponse currentUser(RefreshTokenStore.Session session) {
        try {
            return users.getUserById(session.userId());
        } catch (StatusRuntimeException error) {
            switch (error.getStatus().getCode()) {
                case NOT_FOUND, FAILED_PRECONDITION -> {
                    store.revokeFamily(session.familyId());
                    throw reject(RefreshOutcome.USER_INACTIVE);
                }
                default -> {
                    // PERMISSION_DENIED/UNAUTHENTICATED mean our own service identity was refused: an outage, not
                    // a verdict on this user, so the family must survive it.
                    logger.warn("[REFRESH] User check failed - status: {}", error.getStatus().getCode());
                    throw reject(RefreshOutcome.UNAVAILABLE);
                }
            }
        } catch (RuntimeException error) {
            logger.warn("[REFRESH] User check failed - errorType: {}", error.getClass().getSimpleName());
            throw reject(RefreshOutcome.UNAVAILABLE);
        }
    }

    private AuthenticatedSession accepted(RefreshOutcome outcome, UserResponse user, RefreshTokenStore.Outcome pair) {
        long expiresIn = outcome == RefreshOutcome.SUCCESS ? jwt.getAccessTtlSeconds() : remainingSeconds(pair.accessToken());
        AuthResponseDto response = AuthResponseDto.builder()
                .token(pair.accessToken())
                .expiresIn(expiresIn)
                .userId(pair.session().userId())
                .email(user.getEmail())
                .fullName(user.getFullName())
                .role(user.getRole())
                .build();
        refreshCounters.get(outcome).increment();
        logger.info("[REFRESH] Session refreshed - outcome: {}", outcome.tag());
        return new AuthenticatedSession(response,
                new RefreshTokenStore.IssuedToken(pair.refreshToken(), pair.session().familyId(), pair.refreshExpiresAt()));
    }

    private long remainingSeconds(String accessToken) {
        Instant expiresAt = jwt.extractExpiration(accessToken).toInstant();
        return Math.max(0, Duration.between(Instant.now(), expiresAt).toSeconds());
    }

    private SessionRejectedException reject(RefreshOutcome outcome) {
        refreshCounters.get(outcome).increment();
        logger.info("[REFRESH] Refresh rejected - outcome: {}", outcome.tag());
        return switch (outcome) {
            case ORIGIN_REJECTED -> new SessionRejectedException(HttpStatus.FORBIDDEN, "Origin not allowed", false);
            case MISSING -> new SessionRejectedException(HttpStatus.UNAUTHORIZED, SESSION_ENDED, false);
            case UNAVAILABLE -> new SessionRejectedException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Session renewal is temporarily unavailable", false);
            default -> new SessionRejectedException(HttpStatus.UNAUTHORIZED, SESSION_ENDED, true);
        };
    }
}
