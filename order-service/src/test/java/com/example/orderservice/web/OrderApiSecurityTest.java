package com.example.orderservice.web;

import com.example.orderservice.config.SecurityConfig;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.security.OwnerAccess;
import com.example.orderservice.security.TokenRevocationService;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = OrderApiSecurityTest.ProbeController.class,
        properties = {"jwt.secret=" + OrderApiSecurityTest.SECRET, "spring.cloud.discovery.enabled=false",
                "eureka.client.enabled=false", "spring.boot.admin.client.enabled=false"})
@Import({SecurityConfig.class, ApiExceptionHandler.class, OrderApiSecurityTest.ProbeController.class})
class OrderApiSecurityTest {

    static final String SECRET = "test-only-secret-key-with-at-least-32-bytes!!";
    static final UUID OWNER = UUID.randomUUID();
    static final UUID ORDER = UUID.randomUUID();

    record OwnedThing(UUID id, UUID ownerUserId) {}

    /** Stands in for the trip/order controllers: identity from the JWT, other users' resources answer 404. */
    @RestController
    static class ProbeController {
        private final Map<UUID, OwnedThing> orders = Map.of(ORDER, new OwnedThing(ORDER, OWNER));

        @GetMapping("/api/orders/{id}")
        OwnedThing read(@PathVariable UUID id) {
            return OwnerAccess.readable(Optional.ofNullable(orders.get(id)), OwnedThing::ownerUserId, CurrentUser.require());
        }

        @PostMapping("/api/orders/{id}/cancel")
        OwnedThing cancel(@PathVariable UUID id) {
            return OwnerAccess.owned(Optional.ofNullable(orders.get(id)), OwnedThing::ownerUserId, CurrentUser.require());
        }

        @GetMapping("/api/trips/whoami")
        Map<String, String> whoami() {
            return Map.of("id", CurrentUser.require().id().toString());
        }

        @GetMapping("/api/admin/orders/attention")
        Map<String, String> attention() {
            return Map.of("ok", "true");
        }

        @GetMapping("/api/orders/payments/vnpay/ipn")
        Map<String, String> ipn() {
            return Map.of("RspCode", "99");
        }
    }

    @Autowired MockMvc mvc;
    @MockBean TokenRevocationService revocations;

    static String bearer(String subject, String role) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder()
                .subject(subject).claim("role", role).expirationTime(Date.from(Instant.now().plusSeconds(300))).build());
        jwt.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));
        return "Bearer " + jwt.serialize();
    }

    @Test
    void anonymousCallersGet401OnTripsAndOrders() throws Exception {
        mvc.perform(get("/api/orders/" + ORDER)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
        mvc.perform(get("/api/trips/whoami")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/orders")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/orders/attention")).andExpect(status().isUnauthorized());
    }

    @Test
    void forgedAndRevokedTokensAre401() throws Exception {
        String forged = bearer(OWNER.toString(), "CUSTOMER").replaceAll(".$", "A") + "x";
        mvc.perform(get("/api/orders/" + ORDER).header("Authorization", forged)).andExpect(status().isUnauthorized());
        when(revocations.isRevoked(anyString())).thenReturn(true);
        mvc.perform(get("/api/orders/" + ORDER).header("Authorization", bearer(OWNER.toString(), "CUSTOMER")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ownerReadsAndOtherUsersGet404() throws Exception {
        mvc.perform(get("/api/orders/" + ORDER).header("Authorization", bearer(OWNER.toString(), "CUSTOMER")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(ORDER.toString()));
        mvc.perform(get("/api/orders/" + ORDER).header("Authorization", bearer(UUID.randomUUID().toString(), "CUSTOMER")))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("NOT_FOUND"));
        mvc.perform(post("/api/orders/" + ORDER + "/cancel").header("Authorization", bearer(UUID.randomUUID().toString(), "CUSTOMER")))
                .andExpect(status().isNotFound());
    }

    @Test
    void identityHeadersGrantNothing() throws Exception {
        mvc.perform(get("/api/orders/" + ORDER).header("x-user-id", OWNER.toString())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/orders/" + ORDER).header("Authorization", bearer(UUID.randomUUID().toString(), "CUSTOMER"))
                .header("x-user-id", OWNER.toString())).andExpect(status().isNotFound());
    }

    @Test
    void adminsReadButDoNotMutateGuestOrders() throws Exception {
        String admin = bearer(UUID.randomUUID().toString(), "ADMIN");
        mvc.perform(get("/api/orders/" + ORDER).header("Authorization", admin)).andExpect(status().isOk());
        mvc.perform(post("/api/orders/" + ORDER + "/cancel").header("Authorization", admin)).andExpect(status().isNotFound());
    }

    @Test
    void adminPathsAreAdminOnly() throws Exception {
        mvc.perform(get("/api/admin/orders/attention").header("Authorization", bearer(UUID.randomUUID().toString(), "CUSTOMER")))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("FORBIDDEN"));
        mvc.perform(get("/api/admin/orders/attention").header("Authorization", bearer(UUID.randomUUID().toString(), "ADMIN")))
                .andExpect(status().isOk());
    }

    @Test
    void serviceTokensAreNotUsers() throws Exception {
        mvc.perform(get("/api/orders/" + ORDER).header("Authorization", bearer("order-service", "ADMIN")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/orders/attention").header("Authorization", bearer("booking-service", "ADMIN")))
                .andExpect(status().isForbidden());
    }

    @Test
    void vnpayCallbacksArePublic() throws Exception {
        mvc.perform(get("/api/orders/payments/vnpay/ipn")).andExpect(status().isOk());
        mvc.perform(post("/api/orders/payments/vnpay/ipn")).andExpect(status().isUnauthorized());
    }

    @Test
    void unknownPathsAreDenied() throws Exception {
        mvc.perform(get("/internal/anything").header("Authorization", bearer(OWNER.toString(), "ADMIN")))
                .andExpect(status().isForbidden());
    }
}
