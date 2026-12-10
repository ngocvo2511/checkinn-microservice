package com.example.transportservice.review;

import com.example.transportservice.config.SecurityConfig;
import com.example.transportservice.security.RevenueServiceTokenVerifier;
import com.example.transportservice.security.TokenRevocationService;
import com.example.transportservice.service.ReviewService;
import com.example.transportservice.web.ApiException;
import com.example.transportservice.web.ApiExceptionHandler;
import com.example.transportservice.web.ReviewController;
import com.example.transportservice.web.dto.ReviewDtos.AuthorReview;
import com.example.transportservice.web.dto.ReviewDtos.PublicReview;
import com.example.transportservice.web.dto.ReviewDtos.ReviewPage;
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
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ReviewController.class,
        properties = {"jwt.secret=" + ReviewControllerTest.SECRET, "spring.cloud.discovery.enabled=false",
                "eureka.client.enabled=false", "spring.boot.admin.client.enabled=false"})
@Import({SecurityConfig.class, ApiExceptionHandler.class})
class ReviewControllerTest {

    static final String SECRET = "test-only-secret-key-with-at-least-32-bytes!!";
    private static final String BODY = "{\"rating\":9,\"title\":\"Great\",\"content\":\"A comfortable ride overall.\"}";

    @Autowired MockMvc mvc;
    @MockBean TokenRevocationService revocations;
    @MockBean RevenueServiceTokenVerifier revenueVerifier;
    @MockBean ReviewService reviews;

    static String bearer(String role) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder()
                .subject(UUID.randomUUID().toString()).claim("role", role).expirationTime(Date.from(Instant.now().plusSeconds(300))).build());
        jwt.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));
        return "Bearer " + jwt.serialize();
    }

    @Test
    void createReturns201WithAuthorShapeAndMapsServiceErrors() throws Exception {
        UUID leg = UUID.randomUUID();
        when(reviews.create(any(), any(), any())).thenReturn(new AuthorReview(UUID.randomUUID(), leg, UUID.randomUUID(), 9, "Great",
                "A comfortable ride overall.", Instant.now(), Instant.now()));
        mvc.perform(post("/api/transport/legs/" + leg + "/review").header("Authorization", bearer("CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.orderLegId").value(leg.toString()))
                .andExpect(jsonPath("$.routeId").exists());

        doThrow(ApiException.forbidden()).when(reviews).create(any(), any(), any());
        mvc.perform(post("/api/transport/legs/" + leg + "/review").header("Authorization", bearer("CUSTOMER"))
                .contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isForbidden());
        doThrow(ApiException.notFound()).when(reviews).create(any(), any(), any());
        mvc.perform(post("/api/transport/legs/" + leg + "/review").header("Authorization", bearer("CUSTOMER"))
                .contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isNotFound());
        doThrow(ApiException.conflict("REVIEW_ALREADY_EXISTS", "dup")).when(reviews).create(any(), any(), any());
        mvc.perform(post("/api/transport/legs/" + leg + "/review").header("Authorization", bearer("CUSTOMER"))
                .contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isConflict());
    }

    @Test
    void writesAndLegLookupNeedAToken() throws Exception {
        UUID id = UUID.randomUUID();
        mvc.perform(post("/api/transport/legs/" + id + "/review").contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/transport/legs/" + id + "/review")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/transport/reviews/" + id).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/transport/reviews/" + id)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/transport/operator/routes/" + id + "/reviews")).andExpect(status().isUnauthorized());
        verifyNoInteractions(reviews);
    }

    @Test
    void editDeleteAndLookupMapForbiddenAndNotFound() throws Exception {
        UUID id = UUID.randomUUID();
        doThrow(ApiException.forbidden()).when(reviews).update(any(), any(), any());
        mvc.perform(put("/api/transport/reviews/" + id).header("Authorization", bearer("TRANSPORT_OPERATOR"))
                .contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isForbidden());
        doThrow(ApiException.notFound()).when(reviews).update(any(), any(), any());
        mvc.perform(put("/api/transport/reviews/" + id).header("Authorization", bearer("CUSTOMER"))
                .contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isNotFound());
        org.mockito.Mockito.doThrow(ApiException.forbidden()).when(reviews).delete(any(), any());
        mvc.perform(delete("/api/transport/reviews/" + id).header("Authorization", bearer("CUSTOMER"))).andExpect(status().isForbidden());
        org.mockito.Mockito.doNothing().when(reviews).delete(any(), any());
        mvc.perform(delete("/api/transport/reviews/" + id).header("Authorization", bearer("ADMIN"))).andExpect(status().isNoContent());
        doThrow(ApiException.forbidden()).when(reviews).legStatus(any(), any());
        mvc.perform(get("/api/transport/legs/" + id + "/review").header("Authorization", bearer("CUSTOMER"))).andExpect(status().isForbidden());
        doThrow(ApiException.notFound()).when(reviews).legStatus(any(), any());
        mvc.perform(get("/api/transport/legs/" + id + "/review").header("Authorization", bearer("CUSTOMER"))).andExpect(status().isNotFound());
    }

    @Test
    void publicListNeedsNoTokenAndExposesOnlyPublicFields() throws Exception {
        UUID route = UUID.randomUUID();
        when(reviews.publicReviews(any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(new ReviewPage(List.of(new PublicReview(UUID.randomUUID(), 9, null, "Smooth and punctual.", Instant.now(),
                        PublicReview.VERIFIED)), 1, new BigDecimal("9.0"), 0, 10, 1));
        String json = mvc.perform(get("/api/transport/routes/" + route + "/reviews")).andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1)).andExpect(jsonPath("$.averageRating").value(9.0))
                .andExpect(jsonPath("$.items[0].label").value("VERIFIED_TRAVELLER"))
                .andReturn().getResponse().getContentAsString();
        for (String forbidden : List.of("userId", "authorUserId", "orderLegId", "legId", "holdId", "seat", "orderId", "departureId")) {
            org.assertj.core.api.Assertions.assertThat(json).doesNotContainIgnoringCase(forbidden);
        }

        doThrow(ApiException.notFound()).when(reviews).publicReviews(any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
        mvc.perform(get("/api/transport/routes/" + route + "/reviews")).andExpect(status().isNotFound());
    }

    @Test
    void operatorListRequiresOperatorOrAdminRole() throws Exception {
        UUID route = UUID.randomUUID();
        mvc.perform(get("/api/transport/operator/routes/" + route + "/reviews").header("Authorization", bearer("CUSTOMER")))
                .andExpect(status().isForbidden());
        doThrow(ApiException.forbidden()).when(reviews).operatorReviews(any(), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
        mvc.perform(get("/api/transport/operator/routes/" + route + "/reviews").header("Authorization", bearer("TRANSPORT_OPERATOR")))
                .andExpect(status().isForbidden());
        org.mockito.Mockito.doReturn(new ReviewPage(List.of(), 0, null, 0, 10, 0)).when(reviews)
                .operatorReviews(any(), any(), org.mockito.ArgumentMatchers.anyInt(), org.mockito.ArgumentMatchers.anyInt());
        mvc.perform(get("/api/transport/operator/routes/" + route + "/reviews").header("Authorization", bearer("ADMIN")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.averageRating").doesNotExist());
    }
}
