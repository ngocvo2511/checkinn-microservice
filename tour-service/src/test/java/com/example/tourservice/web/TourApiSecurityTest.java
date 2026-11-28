package com.example.tourservice.web;

import com.example.tourservice.config.SecurityConfig;
import com.example.tourservice.security.Actor;
import com.example.tourservice.security.TokenRevocationService;
import com.example.tourservice.service.PublicTourService;
import com.example.tourservice.service.SlotInventoryService;
import com.example.tourservice.service.TourCatalogService;
import com.example.tourservice.web.dto.TourDtos.TourRequest;
import com.example.tourservice.web.dto.TourDtos.TourView;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {PublicTourController.class, OperatorTourController.class, AdminTourController.class},
        properties = {"jwt.secret=" + TourApiSecurityTest.SECRET, "spring.cloud.discovery.enabled=false",
                "eureka.client.enabled=false", "spring.boot.admin.client.enabled=false"})
@Import({SecurityConfig.class, ApiExceptionHandler.class})
class TourApiSecurityTest {

    static final String SECRET = "test-only-secret-key-with-at-least-32-bytes!!";

    @Autowired MockMvc mvc;
    @MockBean TokenRevocationService revocations;
    @MockBean TourCatalogService catalog;
    @MockBean SlotInventoryService inventory;
    @MockBean PublicTourService publicTours;

    static String bearer(String subject, String role) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder()
                .subject(subject).claim("role", role).expirationTime(Date.from(Instant.now().plusSeconds(300))).build());
        jwt.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));
        return "Bearer " + jwt.serialize();
    }

    @Test
    void transportOperatorsAndCustomersCannotManageTours() throws Exception {
        for (String role : new String[]{"CUSTOMER", "TRANSPORT_OPERATOR", "OWNER"}) {
            mvc.perform(post("/api/tours/operator/tours").header("Authorization", bearer(UUID.randomUUID().toString(), role))
                    .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"x\"}")).andExpect(status().isForbidden());
        }
        verifyNoInteractions(catalog);
    }

    @Test
    void tourOperatorIdentityComesFromTheToken() throws Exception {
        UUID operator = UUID.randomUUID();
        when(catalog.create(any(), any())).thenReturn(mock(TourView.class));
        mvc.perform(post("/api/tours/operator/tours").header("Authorization", bearer(operator.toString(), "TOUR_OPERATOR"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"operatorId\":\"" + UUID.randomUUID() + "\",\"title\":\"x\"}"))
                .andExpect(status().isCreated());
        var actor = ArgumentCaptor.forClass(Actor.class);
        verify(catalog).create(actor.capture(), any(TourRequest.class));
        assertThat(actor.getValue().id()).isEqualTo(operator);
    }

    @Test
    void publicReadsAreAnonymousAndApprovalIsAdminOnly() throws Exception {
        mvc.perform(get("/api/tours/search").param("destinationCityId", UUID.randomUUID().toString())).andExpect(status().isOk());
        mvc.perform(post("/api/tours/admin/tours/" + UUID.randomUUID() + "/approve")
                .header("Authorization", bearer(UUID.randomUUID().toString(), "TOUR_OPERATOR"))).andExpect(status().isForbidden());
    }
}
