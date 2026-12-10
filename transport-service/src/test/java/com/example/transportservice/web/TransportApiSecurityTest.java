package com.example.transportservice.web;

import com.example.transportservice.config.SecurityConfig;
import com.example.transportservice.security.Actor;
import com.example.transportservice.security.TokenRevocationService;
import com.example.transportservice.service.DepartureService;
import com.example.transportservice.service.PublicCatalogService;
import com.example.transportservice.service.RouteService;
import com.example.transportservice.service.SeatInventoryService;
import com.example.transportservice.service.VehicleService;
import com.example.transportservice.web.dto.TransportDtos.RouteRequest;
import com.example.transportservice.web.dto.TransportDtos.RouteView;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {PublicTransportController.class, OperatorTransportController.class, AdminTransportController.class},
        properties = {"jwt.secret=" + TransportApiSecurityTest.SECRET, "spring.cloud.discovery.enabled=false",
                "eureka.client.enabled=false", "spring.boot.admin.client.enabled=false"})
@Import({SecurityConfig.class, ApiExceptionHandler.class})
class TransportApiSecurityTest {

    static final String SECRET = "test-only-secret-key-with-at-least-32-bytes!!";

    @Autowired MockMvc mvc;
    @MockBean TokenRevocationService revocations;
    @MockBean com.example.transportservice.security.RevenueServiceTokenVerifier revenueVerifier;
    @MockBean RouteService routes;
    @MockBean VehicleService vehicles;
    @MockBean DepartureService departures;
    @MockBean SeatInventoryService inventory;
    @MockBean PublicCatalogService catalog;

    static String bearer(String subject, String role) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder()
                .subject(subject).claim("role", role).expirationTime(Date.from(Instant.now().plusSeconds(300))).build());
        jwt.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));
        return "Bearer " + jwt.serialize();
    }

    @Test
    void publicReadsNeedNoToken() throws Exception {
        when(catalog.layouts()).thenReturn(List.of());
        mvc.perform(get("/api/transport/layouts")).andExpect(status().isOk());
    }

    @Test
    void customerCannotUseOperatorEndpointsEvenWithOwnerFieldsInTheBody() throws Exception {
        String body = "{\"operatorId\":\"" + UUID.randomUUID() + "\",\"role\":\"TRANSPORT_OPERATOR\"}";
        mvc.perform(post("/api/transport/operator/routes").header("Authorization", bearer(UUID.randomUUID().toString(), "CUSTOMER"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/transport/operator/routes").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/transport/operator/routes").header("Authorization", bearer(UUID.randomUUID().toString(), "TOUR_OPERATOR"))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        verifyNoInteractions(routes);
    }

    @Test
    void operatorIdentityComesFromTheToken() throws Exception {
        UUID operator = UUID.randomUUID();
        when(routes.create(any(), any())).thenReturn(mock(RouteView.class));
        mvc.perform(post("/api/transport/operator/routes").header("Authorization", bearer(operator.toString(), "TRANSPORT_OPERATOR"))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"operatorId\":\"" + UUID.randomUUID() + "\",\"originCityId\":\"" + UUID.randomUUID()
                        + "\",\"destinationCityId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated());
        var actor = ArgumentCaptor.forClass(Actor.class);
        verify(routes).create(actor.capture(), any(RouteRequest.class));
        assertThat(actor.getValue().id()).isEqualTo(operator);
    }

    @Test
    void onlyAdminsReviewRoutes() throws Exception {
        UUID route = UUID.randomUUID();
        mvc.perform(post("/api/transport/admin/routes/" + route + "/approve")
                .header("Authorization", bearer(UUID.randomUUID().toString(), "TRANSPORT_OPERATOR"))).andExpect(status().isForbidden());
        when(routes.approve(route)).thenReturn(mock(RouteView.class));
        mvc.perform(post("/api/transport/admin/routes/" + route + "/approve")
                .header("Authorization", bearer(UUID.randomUUID().toString(), "ADMIN"))).andExpect(status().isOk());
    }

    @Test
    void serviceTokensAreNotUsers() throws Exception {
        mvc.perform(get("/api/transport/operator/routes").header("Authorization", bearer("order-service", "ADMIN")))
                .andExpect(status().isForbidden());
    }
}
