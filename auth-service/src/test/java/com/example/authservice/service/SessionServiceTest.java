package com.example.authservice.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.checkinn.user.grpc.UserResponse;
import io.grpc.Status;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@Testcontainers(disabledWithoutDocker = true)
class SessionServiceTest {
    private static final String SECRET = "unit-only-session-service-signing-key-not-production-0123456789";
    private static final String ORIGIN = "http://localhost:3000";

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static LettuceConnectionFactory factory;
    static StringRedisTemplate redis;

    final RefreshTokenStoreTest.MutableClock clock = new RefreshTokenStoreTest.MutableClock(Instant.now());
    final UUID user = UUID.randomUUID();
    final String generation = UUID.randomUUID().toString();
    final UserGrpcClient users = mock(UserGrpcClient.class);
    final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    final List<String> issuedValues = new ArrayList<>();
    final Logger logger = (Logger) LoggerFactory.getLogger("com.example.authservice");
    final ListAppender<ILoggingEvent> captured = new ListAppender<>();
    Level oldLevel;
    RefreshTokenStore store;
    JwtService jwt;
    TokenRevocationService revocations;
    SessionService sessions;

    @BeforeAll static void connect() {
        factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(6379)));
        factory.afterPropertiesSet();
        factory.start();
        redis = new StringRedisTemplate(factory);
    }

    @AfterAll static void disconnect() {
        if (factory != null) factory.destroy();
    }

    @BeforeEach void setUp() {
        redis.execute(connection -> { connection.serverCommands().flushAll(); return null; }, true);
        redis.opsForValue().set("auth:session-generation:" + user, generation);
        store = new RefreshTokenStore(redis, SECRET, Duration.ofDays(7), Duration.ofDays(30), Duration.ofSeconds(30), clock);
        jwt = new JwtService();
        ReflectionTestUtils.setField(jwt, "secret", SECRET);
        jwt.init();
        revocations = new TokenRevocationService(redis);
        sessions = service(store, revocations);
        when(users.getUserById(user)).thenReturn(account("CUSTOMER"));
        oldLevel = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        captured.start();
        logger.addAppender(captured);
    }

    @AfterEach void assertNoRefreshSecretWasLogged() {
        logger.detachAppender(captured);
        captured.stop();
        logger.setLevel(oldLevel);
        String text = captured.list.stream().map(ILoggingEvent::getFormattedMessage).collect(Collectors.joining("\n"));
        for (String value : issuedValues) {
            assertThat(text).doesNotContain(value, RefreshTokenStore.sha256(value));
        }
    }

    SessionService service(RefreshTokenStore store, TokenRevocationService revocations) {
        return new SessionService(store, users, jwt, revocations, new FrontendOriginPolicy(List.of(ORIGIN)), meters);
    }

    UserResponse account(String role) {
        return UserResponse.newBuilder().setId(user.toString()).setEmail("synthetic@example.invalid")
                .setFullName("Synthetic User").setRole(role).build();
    }

    String login() {
        return track(store.issue(user, generation).value());
    }

    String track(String value) {
        issuedValues.add(value);
        return value;
    }

    AuthenticatedSession refresh(String token) {
        AuthenticatedSession result = sessions.refresh(ORIGIN, token);
        track(result.refreshToken().value());
        return result;
    }

    static StringRedisTemplate unreachableRedis() {
        return mock(StringRedisTemplate.class, invocation -> {
            throw new RedisConnectionFailureException("synthetic outage");
        });
    }

    void assertEnded(String token) {
        assertThat(store.inspect(token).status()).isNotIn(RefreshTokenStore.Status.VALID, RefreshTokenStore.Status.GRACE);
    }

    double count(String outcome) {
        return meters.counter("auth.refresh", "outcome", outcome).count();
    }

    void rejected(Runnable call, int status, boolean clearCookie, String outcome) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(SessionRejectedException.class, error -> {
            assertThat(error.getStatusCode().value()).isEqualTo(status);
            assertThat(error.clearCookie()).isEqualTo(clearCookie);
        });
        assertThat(count(outcome)).isEqualTo(1);
    }

    @Test void validRefreshRotatesTheTokenAndSignsAFreshAccessToken() {
        String first = login();
        AuthenticatedSession result = refresh(first);

        assertThat(result.refreshToken().value()).isNotEqualTo(first);
        assertThat(result.refreshToken().expiresAt()).isAfter(clock.instant());
        assertThat(result.response().getExpiresIn()).isEqualTo(900);
        var claims = jwt.parseToken(result.response().getToken()).getBody();
        assertThat(claims.getSubject()).isEqualTo(user.toString());
        assertThat(claims.get("role", String.class)).isEqualTo("CUSTOMER");
        assertThat(claims.get("sessionGeneration", String.class)).isEqualTo(generation);
        assertThat(result.response().getEmail()).isEqualTo("synthetic@example.invalid");
        assertThat(count("success")).isEqualTo(1);

        clock.advance(Duration.ofSeconds(31));
        rejected(() -> sessions.refresh(ORIGIN, first), 401, true, "reused");
    }

    @Test void missingCookieIs401WithoutTouchingTheStore() {
        rejected(() -> sessions.refresh(ORIGIN, null), 401, false, "missing");
        verifyNoInteractions(users);
    }

    @Test void unknownTokenIsInvalid() {
        rejected(() -> sessions.refresh(ORIGIN, "A".repeat(43)), 401, true, "invalid");
    }

    @Test void concurrentReplayWithinGraceGetsTheWinnersPair() {
        String first = login();
        AuthenticatedSession winner = refresh(first);
        AuthenticatedSession replay = refresh(first);

        assertThat(replay.refreshToken().value()).isEqualTo(winner.refreshToken().value());
        assertThat(replay.response().getToken()).isEqualTo(winner.response().getToken());
        assertThat(replay.response().getExpiresIn()).isBetween(890L, 900L);
        assertThat(count("grace")).isEqualTo(1);
    }

    @Test void reuseAfterGraceRevokesTheWholeFamily() {
        String first = login();
        String second = refresh(first).refreshToken().value();
        clock.advance(Duration.ofSeconds(31));

        rejected(() -> sessions.refresh(ORIGIN, first), 401, true, "reused");
        assertThatThrownBy(() -> sessions.refresh(ORIGIN, second)).isInstanceOf(SessionRejectedException.class);
    }

    @Test void idleExpiryIsInvalid() {
        String first = login();
        clock.advance(Duration.ofDays(7).plusSeconds(1));
        rejected(() -> sessions.refresh(ORIGIN, first), 401, true, "invalid");
    }

    @Test void deletedOrLockedUserEndsTheFamily() {
        String first = login();
        when(users.getUserById(user)).thenThrow(Status.NOT_FOUND.asRuntimeException());
        rejected(() -> sessions.refresh(ORIGIN, first), 401, true, "user_inactive");
        assertEnded(first);
    }

    @Test void changedGenerationEndsTheFamily() {
        String first = login();
        redis.opsForValue().set("auth:session-generation:" + user, UUID.randomUUID().toString());

        rejected(() -> sessions.refresh(ORIGIN, first), 401, true, "generation_changed");
        assertEnded(first);
    }

    @Test void legacyFamilyWithoutGenerationStillRefreshes() {
        redis.delete("auth:session-generation:" + user);
        String first = track(store.issue(user, "").value());
        assertThat(jwt.parseToken(refresh(first).response().getToken()).getBody().get("sessionGeneration", String.class)).isEmpty();
    }

    @Test void currentRoleIsReadOnEveryRefresh() {
        String first = login();
        when(users.getUserById(user)).thenReturn(account("TOUR_OPERATOR"));

        AuthenticatedSession result = refresh(first);
        assertThat(jwt.parseToken(result.response().getToken()).getBody().get("role", String.class)).isEqualTo("TOUR_OPERATOR");
        assertThat(result.response().getRole()).isEqualTo("TOUR_OPERATOR");
    }

    @Test void foreignOrMissingOriginIsRejectedWithoutRotating() {
        String first = login();
        assertThatThrownBy(() -> sessions.refresh("https://evil.example", first))
                .isInstanceOfSatisfying(SessionRejectedException.class, error -> {
                    assertThat(error.getStatusCode().value()).isEqualTo(403);
                    assertThat(error.clearCookie()).isFalse();
                });
        assertThatThrownBy(() -> sessions.refresh(null, first)).isInstanceOf(SessionRejectedException.class);
        assertThat(count("origin_rejected")).isEqualTo(2);
        verifyNoInteractions(users);
        assertThat(store.inspect(first).status()).isEqualTo(RefreshTokenStore.Status.VALID);
    }

    @Test void redisDownIs503() {
        String first = login();
        StringRedisTemplate broken = unreachableRedis();
        sessions = service(new RefreshTokenStore(broken, SECRET, Duration.ofDays(7), Duration.ofDays(30),
                Duration.ofSeconds(30), clock), new TokenRevocationService(broken));

        rejected(() -> sessions.refresh(ORIGIN, first), 503, false, "unavailable");
    }

    @Test void generationStoreDownIs503AndKeepsTheRotation() {
        String first = login();
        sessions = service(store, new TokenRevocationService(unreachableRedis()));

        rejected(() -> sessions.refresh(ORIGIN, first), 503, false, "unavailable");
        assertThat(store.inspect(first).status()).isEqualTo(RefreshTokenStore.Status.VALID);
    }

    @Test void userServiceDownIs503AndDoesNotConsumeTheRotation() {
        String first = login();
        when(users.getUserById(user)).thenThrow(Status.UNAVAILABLE.asRuntimeException())
                .thenThrow(Status.PERMISSION_DENIED.asRuntimeException())
                .thenReturn(account("CUSTOMER"));

        rejected(() -> sessions.refresh(ORIGIN, first), 503, false, "unavailable");
        assertThatThrownBy(() -> sessions.refresh(ORIGIN, first))
                .isInstanceOfSatisfying(SessionRejectedException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(503));
        assertThat(refresh(first).refreshToken().value()).isNotEqualTo(first);
        assertThat(count("success")).isEqualTo(1);
    }

    @Test void logoutRevokesTheAccessTokenAndTheFamily() {
        String first = login();
        String access = jwt.generateToken(user, "CUSTOMER", generation);

        sessions.logout(ORIGIN, "Bearer " + access, first);

        assertThat(revocations.isRevoked(access, user, generation)).isTrue();
        assertThatThrownBy(() -> sessions.refresh(ORIGIN, first))
                .isInstanceOfSatisfying(SessionRejectedException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(401));
    }

    @Test void logoutWithoutAUsableAccessTokenStillEndsTheFamily() {
        String first = login();
        sessions.logout(ORIGIN, null, first);
        assertEnded(first);

        String second = login();
        sessions.logout(ORIGIN, "Bearer not-a-jwt", second);
        assertEnded(second);
    }

    @Test void logoutWithoutCookieOrTokenSucceeds() {
        assertThatCode(() -> sessions.logout(ORIGIN, null, null)).doesNotThrowAnyException();
    }

    @Test void logoutFromAForeignOriginChangesNothing() {
        String first = login();
        assertThatThrownBy(() -> sessions.logout("https://evil.example", null, first))
                .isInstanceOfSatisfying(SessionRejectedException.class, error -> assertThat(error.getStatusCode().value()).isEqualTo(403));
        assertThat(store.inspect(first).status()).isEqualTo(RefreshTokenStore.Status.VALID);
    }
}
