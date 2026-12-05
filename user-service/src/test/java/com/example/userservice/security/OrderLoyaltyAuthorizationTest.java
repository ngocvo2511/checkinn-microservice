package com.example.userservice.security;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.example.userservice.config.SecurityConfig;
import com.example.userservice.controller.LoyaltyPointsController;
import com.example.userservice.controller.OrderLoyaltyController;
import com.example.userservice.dto.order.*;
import com.example.userservice.exception.OrderLoyaltyException;
import com.example.userservice.service.LoyaltyPointsService;
import com.example.userservice.service.OrderLoyaltyService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(value = {OrderLoyaltyController.class, LoyaltyPointsController.class},
        properties = {"spring.cloud.config.enabled=false", "spring.cloud.discovery.enabled=false",
                "jwt.secret=" + OrderLoyaltyAuthorizationTest.SECRET})
@Import({SecurityConfig.class, JwtMdcFilter.class, JwtService.class, OrderServiceTokenVerifier.class,
        com.example.userservice.config.OrderLoyaltyAuthConfig.class})
class OrderLoyaltyAuthorizationTest {
    static final String SECRET = "synthetic-test-signing-key-0123456789-abcdefghijklmnopqrstuvwxyz";
    static final UUID USER = UUID.randomUUID();
    static final UUID RESERVATION = UUID.randomUUID();
    static final String RESERVE_BODY = "{\"commandId\":\"" + UUID.randomUUID() + "\",\"userId\":\"" + USER + "\",\"orderId\":\""
            + UUID.randomUUID() + "\",\"reservationId\":\"" + RESERVATION + "\",\"pointsToUse\":10,\"orderAmount\":1000000,"
            + "\"holdExpiresAt\":\"2098-01-01T00:00:00Z\"}";

    @Autowired MockMvc mvc;
    @MockBean TokenRevocationService revocation;
    @MockBean OrderLoyaltyService orders;
    @MockBean LoyaltyPointsService points;

    @BeforeEach void defaults() {
        when(orders.reserve(any())).thenReturn(new OrderPointsReservationResponse(RESERVATION, UUID.randomUUID(), USER, 10, 1000,
                BigDecimal.TEN, Instant.parse("2098-01-01T00:00:00Z"), "HELD", 0));
    }

    @Test void validOrderServiceTokenIsAccepted() throws Exception {
        reserve(orderToken()).andExpect(status().isOk()).andExpect(jsonPath("$.state").value("HELD"));
        reserve(token("order-service", "ORDER_SERVICE", List.of("payment-service", "user-service"), Duration.ofMinutes(5), 0, SignatureAlgorithm.HS256))
                .andExpect(status().isOk());
        verify(orders, times(2)).reserve(any());
    }

    @Test void missingOrInvalidTokensAreUnauthorized() throws Exception {
        reserve(null).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        reserve("not-a-jwt").andExpect(status().isUnauthorized());
        String foreign = Jwts.builder().setSubject("order-service").claim("role", "ORDER_SERVICE").setAudience("user-service")
                .setIssuedAt(new Date()).setExpiration(Date.from(Instant.now().plusSeconds(60)))
                .signWith(Keys.hmacShaKeyFor("another-key-that-is-long-enough-for-hs256-signing-000000".getBytes(StandardCharsets.UTF_8)), SignatureAlgorithm.HS256)
                .compact();
        reserve(foreign).andExpect(status().isUnauthorized());
        reserve(token("order-service", "ORDER_SERVICE", "user-service", Duration.ofMinutes(5), -600, SignatureAlgorithm.HS256))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(orders);
    }

    @Test void otherIdentitiesAreForbidden() throws Exception {
        reserve(token(USER.toString(), "CUSTOMER", "user-service", Duration.ofMinutes(5), 0, SignatureAlgorithm.HS256))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        reserve(token(USER.toString(), "ADMIN", "user-service", Duration.ofMinutes(5), 0, SignatureAlgorithm.HS256)).andExpect(status().isForbidden());
        reserve(token("booking-service", "BOOKING_SERVICE", "user-service", Duration.ofMinutes(5), 0, SignatureAlgorithm.HS256)).andExpect(status().isForbidden());
        reserve(token("order-service", "BOOKING_SERVICE", "user-service", Duration.ofMinutes(5), 0, SignatureAlgorithm.HS256)).andExpect(status().isForbidden());
        reserve(token("booking-service", "ORDER_SERVICE", "user-service", Duration.ofMinutes(5), 0, SignatureAlgorithm.HS256)).andExpect(status().isForbidden());
        verifyNoInteractions(orders);
    }

    @Test void orderServiceTokensOutsideThePolicyAreRejected() throws Exception {
        reserve(token("order-service", "ORDER_SERVICE", null, Duration.ofMinutes(5), 0, SignatureAlgorithm.HS256)).andExpect(status().isUnauthorized());
        reserve(token("order-service", "ORDER_SERVICE", "booking-service", Duration.ofMinutes(5), 0, SignatureAlgorithm.HS256)).andExpect(status().isUnauthorized());
        reserve(token("order-service", "ORDER_SERVICE", "user-service", Duration.ofMinutes(10), 0, SignatureAlgorithm.HS256)).andExpect(status().isUnauthorized());
        reserve(token("order-service", "ORDER_SERVICE", "user-service", Duration.ofMinutes(5), 120, SignatureAlgorithm.HS256)).andExpect(status().isUnauthorized());
        reserve(token("order-service", "ORDER_SERVICE", "user-service", Duration.ofMinutes(5), 0, SignatureAlgorithm.HS512)).andExpect(status().isUnauthorized());
        String withoutIssuedAt = Jwts.builder().setSubject("order-service").claim("role", "ORDER_SERVICE").setAudience("user-service")
                .setExpiration(Date.from(Instant.now().plusSeconds(60))).signWith(key(), SignatureAlgorithm.HS256).compact();
        reserve(withoutIssuedAt).andExpect(status().isUnauthorized());
        verifyNoInteractions(orders);
    }

    @Test void revokedOrderServiceTokenIsUnauthorized() throws Exception {
        String token = orderToken();
        when(revocation.isRevoked(token)).thenReturn(true);
        reserve(token).andExpect(status().isUnauthorized());
        verifyNoInteractions(orders);
    }

    @Test void everyOrderEndpointRequiresTheOrderServiceToken() throws Exception {
        String booking = bookingToken();
        String base = "/api/loyalty-points/orders";
        mvc.perform(get(base + "/reservations/" + RESERVATION).header("Authorization", "Bearer " + booking)).andExpect(status().isForbidden());
        for (String path : List.of("/reservations/" + RESERVATION + "/commit", "/reservations/" + RESERVATION + "/release",
                "/reservations/" + RESERVATION + "/returns", "/legs/" + UUID.randomUUID() + "/earn")) {
            mvc.perform(post(base + path).contentType("application/json").content("{}")).andExpect(status().isUnauthorized());
            mvc.perform(post(base + path).contentType("application/json").content("{}").header("Authorization", "Bearer " + booking))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(orders);
        String order = orderToken();
        mvc.perform(get(base + "/reservations/" + RESERVATION).header("Authorization", "Bearer " + order)).andExpect(status().isOk());
        mvc.perform(post(base + "/reservations/" + RESERVATION + "/commit").contentType("application/json").content("{}")
                .header("Authorization", "Bearer " + order)).andExpect(status().isOk());
        mvc.perform(post(base + "/reservations/" + RESERVATION + "/release").contentType("application/json").content("{}")
                .header("Authorization", "Bearer " + order)).andExpect(status().isOk());
        mvc.perform(post(base + "/reservations/" + RESERVATION + "/returns").contentType("application/json").content("{}")
                .header("Authorization", "Bearer " + order)).andExpect(status().isOk());
        mvc.perform(post(base + "/legs/" + UUID.randomUUID() + "/earn").contentType("application/json").content("{}")
                .header("Authorization", "Bearer " + order)).andExpect(status().isOk());
        verify(orders).get(RESERVATION);
        verify(orders).commit(eq(RESERVATION), any());
        verify(orders).release(eq(RESERVATION), any());
        verify(orders).returnPoints(eq(RESERVATION), any());
        verify(orders).earn(any(), any());
    }

    @Test void callerIsCheckedBeforeTheBodyOrPathIsRead() throws Exception {
        String base = "/api/loyalty-points/orders";
        mvc.perform(post(base + "/reservations").contentType("application/json").content("{not json"))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        mvc.perform(post(base + "/reservations").contentType("application/json").content("{\"commandId\":\"1-1-1-1-1\"}")
                .header("Authorization", "Bearer " + bookingToken())).andExpect(status().isForbidden());
        mvc.perform(get(base + "/reservations/not-a-uuid")).andExpect(status().isUnauthorized());
        mvc.perform(post(base + "/legs/not-a-uuid/earn").contentType("text/plain").content("x")).andExpect(status().isUnauthorized());
        verifyNoInteractions(orders);
        mvc.perform(post(base + "/reservations").contentType("application/json").content("{not json")
                .header("Authorization", "Bearer " + orderToken())).andExpect(status().isBadRequest());
    }

    @Test void bookingEndpointsRejectTheOrderServiceIdentity() throws Exception {
        String order = orderToken();
        mvc.perform(post("/api/loyalty-points/earn").param("userId", USER.toString()).param("bookingId", UUID.randomUUID().toString())
                .param("totalAmount", "1000").header("Authorization", "Bearer " + order)).andExpect(status().isForbidden());
        mvc.perform(post("/api/loyalty-points/use").contentType("application/json")
                .content("{\"userId\":\"" + USER + "\",\"bookingId\":\"" + UUID.randomUUID() + "\",\"pointsToUse\":1}")
                .header("Authorization", "Bearer " + order)).andExpect(status().isForbidden());
        mvc.perform(post("/api/loyalty-points/quote").contentType("application/json")
                .content("{\"userId\":\"" + USER + "\",\"pointsToUse\":1,\"totalAmount\":1000}")
                .header("Authorization", "Bearer " + order)).andExpect(status().isForbidden());
        mvc.perform(post("/api/loyalty-points/reserve").contentType("application/json")
                .content("{\"userId\":\"" + USER + "\",\"bookingId\":\"" + UUID.randomUUID() + "\",\"pointsToUse\":1,\"totalAmount\":1000,\"holdExpiresAt\":\"2098-01-01T00:00:00Z\"}")
                .header("Authorization", "Bearer " + order)).andExpect(status().isForbidden());
        mvc.perform(post("/api/loyalty-points/refund").param("userId", USER.toString()).param("bookingId", UUID.randomUUID().toString())
                .header("Authorization", "Bearer " + order)).andExpect(status().isForbidden());
        verifyNoInteractions(points);
        mvc.perform(post("/api/loyalty-points/refund").param("userId", USER.toString()).param("bookingId", UUID.randomUUID().toString())
                .header("Authorization", "Bearer " + bookingToken())).andExpect(status().isOk());
    }

    @Test void orderLoyaltyErrorCodesReachTheEnvelope() throws Exception {
        when(orders.reserve(any())).thenThrow(new OrderLoyaltyException(OrderLoyaltyErrorCode.INSUFFICIENT_POINTS, "Insufficient points"));
        reserve(orderToken()).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INSUFFICIENT_POINTS"))
                .andExpect(jsonPath("$.path").value("/api/loyalty-points/orders/reservations"));
        when(orders.get(any())).thenThrow(new OrderLoyaltyException(OrderLoyaltyErrorCode.RESERVATION_NOT_FOUND, "Reservation not found"));
        mvc.perform(get("/api/loyalty-points/orders/reservations/" + RESERVATION).header("Authorization", "Bearer " + orderToken()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESERVATION_NOT_FOUND"));
        when(orders.earn(any(), any())).thenThrow(new OrderLoyaltyException(OrderLoyaltyErrorCode.DEPENDENCY_UNAVAILABLE, "Points conversion rate unavailable"));
        mvc.perform(post("/api/loyalty-points/orders/legs/" + UUID.randomUUID() + "/earn").contentType("application/json").content("{}")
                .header("Authorization", "Bearer " + orderToken()))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"))
                .andExpect(jsonPath("$.message").value(containsString("rate unavailable")));
    }

    ResultActions reserve(String token) throws Exception {
        var request = post("/api/loyalty-points/orders/reservations").contentType("application/json").content(RESERVE_BODY);
        if (token != null) request = request.header("Authorization", "Bearer " + token);
        return mvc.perform(request);
    }

    static String orderToken() {
        return token("order-service", "ORDER_SERVICE", "user-service", Duration.ofMinutes(5), 0, SignatureAlgorithm.HS256);
    }

    static String bookingToken() {
        return Jwts.builder().setSubject("booking-service").claim("role", "BOOKING_SERVICE").setIssuedAt(new Date())
                .setExpiration(Date.from(Instant.now().plusSeconds(300))).signWith(key(), SignatureAlgorithm.HS256).compact();
    }

    /** issuedOffsetSeconds shifts iat (and exp with it) relative to now. */
    static String token(String subject, String role, Object audience, Duration lifetime, long issuedOffsetSeconds, SignatureAlgorithm algorithm) {
        Instant issued = Instant.now().plusSeconds(issuedOffsetSeconds);
        var builder = Jwts.builder().setSubject(subject).claim("role", role).setIssuedAt(Date.from(issued))
                .setExpiration(Date.from(issued.plus(lifetime)));
        if (audience != null) builder.claim("aud", audience);
        return builder.signWith(key(), algorithm).compact();
    }

    static java.security.Key key() { return Keys.hmacShaKeyFor(SECRET.getBytes()); }
}
