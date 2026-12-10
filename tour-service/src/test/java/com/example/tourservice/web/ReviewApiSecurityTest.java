package com.example.tourservice.web;

import com.example.tourservice.config.SecurityConfig;
import com.example.tourservice.review.ReviewService;
import com.example.tourservice.security.Actor;
import com.example.tourservice.security.TokenRevocationService;
import com.example.tourservice.web.dto.ReviewDtos.AuthorReview;
import com.example.tourservice.web.dto.ReviewDtos.PublicReview;
import com.example.tourservice.web.dto.ReviewDtos.ReviewPage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.example.tourservice.web.TourApiSecurityTest.bearer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = ReviewController.class,
        properties = {"jwt.secret=" + TourApiSecurityTest.SECRET, "spring.cloud.discovery.enabled=false",
                "eureka.client.enabled=false", "spring.boot.admin.client.enabled=false"})
@Import({SecurityConfig.class, ApiExceptionHandler.class})
class ReviewApiSecurityTest {

    private static final String BODY = "{\"rating\":8,\"title\":\"t\",\"content\":\"A wonderful trip indeed\"}";

    @Autowired MockMvc mvc;
    @MockBean TokenRevocationService revocations;
    @MockBean ReviewService reviews;

    @Test
    void authorIdentityComesFromTheTokenSubject() throws Exception {
        UUID user = UUID.randomUUID(), leg = UUID.randomUUID();
        when(reviews.create(any(), eq(leg), any())).thenReturn(new AuthorReview(UUID.randomUUID(), leg, UUID.randomUUID(), 8, "t",
                "A wonderful trip indeed", Instant.now(), Instant.now()));
        mvc.perform(post("/api/tours/legs/" + leg + "/review").header("Authorization", bearer(user.toString(), "CUSTOMER"))
                        .header("x-user-id", UUID.randomUUID().toString()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":8,\"content\":\"A wonderful trip indeed\",\"userId\":\"" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.tourId").exists()).andExpect(jsonPath("$.orderLegId").value(leg.toString()));
        ArgumentCaptor<Actor> actor = ArgumentCaptor.forClass(Actor.class);
        verify(reviews).create(actor.capture(), eq(leg), any());
        assertThat(actor.getValue().id()).isEqualTo(user);
    }

    @Test
    void authenticatedEndpointsRejectAnonymousAndServiceTokens() throws Exception {
        UUID id = UUID.randomUUID();
        mvc.perform(post("/api/tours/legs/" + id + "/review").contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/tours/legs/" + id + "/review")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/tours/reviews/" + id).contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/tours/reviews/" + id)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/tours/legs/" + id + "/review").header("Authorization", bearer("order-service", "ORDER_SERVICE")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(reviews);
    }

    @Test
    void publicListNeedsNoTokenAndCarriesNoIdentifiers() throws Exception {
        UUID tour = UUID.randomUUID();
        when(reviews.publicReviews(tour, 0, 10)).thenReturn(new ReviewPage(
                List.of(new PublicReview(UUID.randomUUID(), 9, null, "Lovely", Instant.now(), "VERIFIED_TRAVELLER")), 1, 9.0, 0, 10, 1));
        String json = mvc.perform(get("/api/tours/" + tour + "/reviews")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].label").value("VERIFIED_TRAVELLER")).andExpect(jsonPath("$.averageRating").value(9.0))
                .andReturn().getResponse().getContentAsString();
        assertThat(json).doesNotContain("orderLegId", "userId", "holdId", "tourId", "author");
    }

    @Test
    void operatorPreviewIsRestrictedToOperatorsAndAdmins() throws Exception {
        UUID tour = UUID.randomUUID();
        for (String role : new String[]{"CUSTOMER", "OWNER", "TRANSPORT_OPERATOR"}) {
            mvc.perform(get("/api/tours/operator/tours/" + tour + "/reviews").header("Authorization", bearer(UUID.randomUUID().toString(), role)))
                    .andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/tours/operator/tours/" + tour + "/reviews")).andExpect(status().isUnauthorized());
        verifyNoInteractions(reviews);
        when(reviews.operatorReviews(any(), eq(tour), eq(0), eq(10))).thenReturn(new ReviewPage(List.of(), 0, null, 0, 10, 0));
        mvc.perform(get("/api/tours/operator/tours/" + tour + "/reviews").header("Authorization", bearer(UUID.randomUUID().toString(), "TOUR_OPERATOR")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/tours/operator/tours/" + tour + "/reviews").header("Authorization", bearer(UUID.randomUUID().toString(), "ADMIN")))
                .andExpect(status().isOk());
    }

    @Test
    void deleteReturnsNoContent() throws Exception {
        UUID id = UUID.randomUUID();
        mvc.perform(delete("/api/tours/reviews/" + id).header("Authorization", bearer(UUID.randomUUID().toString(), "CUSTOMER")))
                .andExpect(status().isNoContent());
    }
}
