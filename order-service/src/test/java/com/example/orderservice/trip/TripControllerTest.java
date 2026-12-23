package com.example.orderservice.trip;

import com.example.orderservice.config.SecurityConfig;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.security.TokenRevocationService;
import com.example.orderservice.trip.dto.PageView;
import com.example.orderservice.trip.dto.TripDtos.TripDetail;
import com.example.orderservice.web.ApiException;
import com.example.orderservice.web.ApiExceptionHandler;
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

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = TripController.class,
        properties = {"jwt.secret=" + TripControllerTest.SECRET, "spring.cloud.discovery.enabled=false",
                "eureka.client.enabled=false", "spring.boot.admin.client.enabled=false"})
@Import({SecurityConfig.class, ApiExceptionHandler.class})
class TripControllerTest {

    static final String SECRET = "test-only-secret-key-with-at-least-32-bytes!!";
    static final UUID USER = UUID.randomUUID();
    static final UUID TRIP = UUID.randomUUID();
    static final UUID DAY = UUID.randomUUID();
    static final UUID ITEM = UUID.randomUUID();
    static final String BODY = "{\"title\":\"Da Nang\",\"destination\":\"Da Nang\",\"startDate\":\"2027-01-10\",\"endDate\":\"2027-01-13\"}";
    static final String PLACE_INPUT = "{\"type\":\"PLACE\",\"selection\":{\"placeId\":\"" + UUID.randomUUID() + "\"}}";

    @Autowired MockMvc mvc;
    @MockBean TripService trips;
    @MockBean TripItemService items;
    @MockBean TripFromItineraryService fromItinerary;
    @MockBean TokenRevocationService revocations;

    static String bearer(String subject, String role) throws Exception {
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder()
                .subject(subject).claim("role", role).expirationTime(Date.from(Instant.now().plusSeconds(300))).build());
        jwt.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));
        return "Bearer " + jwt.serialize();
    }

    static String user() throws Exception {
        return bearer(USER.toString(), "USER");
    }

    TripDetail detail() {
        return new TripDetail(TRIP, "Da Nang", "Da Nang", LocalDate.parse("2027-01-10"), LocalDate.parse("2027-01-13"), 4, 0, 0,
                Instant.parse("2027-01-01T00:00:00Z"), Instant.parse("2027-01-01T00:00:00Z"), 0L, List.of());
    }

    @Test
    void anonymousCallsAreUnauthorized() throws Exception {
        mvc.perform(get("/api/trips")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("UNAUTHORIZED"));
        mvc.perform(post("/api/trips").contentType(MediaType.APPLICATION_JSON).content(BODY)).andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/trips/" + TRIP)).andExpect(status().isUnauthorized());
    }

    @Test
    void serviceTokenCannotUseTripEndpoints() throws Exception {
        mvc.perform(get("/api/trips").header("Authorization", bearer("booking-service", "BOOKING_SERVICE")))
                .andExpect(status().isForbidden());
    }

    @Test
    void createReturns201WithOwnerFromJwt() throws Exception {
        when(trips.create(any(CurrentUser.class), any())).thenReturn(detail());
        mvc.perform(post("/api/trips").header("Authorization", user()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(TRIP.toString()))
                .andExpect(jsonPath("$.startDate").value("2027-01-10"))
                .andExpect(jsonPath("$.createdAt").value("2027-01-01T00:00:00Z"))
                .andExpect(jsonPath("$.days").isArray());
        verify(trips).create(eq(new CurrentUser(USER, "USER")), any());
    }

    @Test
    void validationErrorsUseTheContractEnvelope() throws Exception {
        when(trips.create(any(CurrentUser.class), any())).thenThrow(TripErrors.validation(Map.of("title", "must not be blank")));
        mvc.perform(post("/api/trips").header("Authorization", user()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.fields.title").value("must not be blank"));
    }

    @Test
    void malformedBodyIs400() throws Exception {
        mvc.perform(post("/api/trips").header("Authorization", user()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"x\",\"startDate\":\"not-a-date\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
    }

    @Test
    void tooLongTripIsReportedWithItsCode() throws Exception {
        when(trips.create(any(CurrentUser.class), any())).thenThrow(TripErrors.tripTooLong());
        mvc.perform(post("/api/trips").header("Authorization", user()).contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("TRIP_TOO_LONG"));
    }

    @Test
    void listIsPagedAndPassesPagingThrough() throws Exception {
        when(trips.list(any(CurrentUser.class), eq(1), eq(5))).thenReturn(new PageView<>(List.of(), 1, 5, 7));
        mvc.perform(get("/api/trips?page=1&size=5").header("Authorization", user()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1)).andExpect(jsonPath("$.size").value(5)).andExpect(jsonPath("$.totalItems").value(7));
    }

    @Test
    void otherUsersTripIs404() throws Exception {
        when(trips.get(any(CurrentUser.class), eq(TRIP))).thenThrow(ApiException.notFound());
        mvc.perform(get("/api/trips/" + TRIP).header("Authorization", bearer(UUID.randomUUID().toString(), "USER")))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void staleTripVersionIs409() throws Exception {
        when(trips.update(any(CurrentUser.class), eq(TRIP), any())).thenThrow(TripErrors.staleVersion());
        mvc.perform(put("/api/trips/" + TRIP).header("Authorization", user()).contentType(MediaType.APPLICATION_JSON)
                        .content(BODY.replace("}", ",\"version\":1}")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("STALE_VERSION"));
    }

    @Test
    void staleItemVersionIs409AndDeletesAre204() throws Exception {
        when(items.update(any(CurrentUser.class), eq(TRIP), eq(ITEM), any())).thenThrow(TripErrors.staleVersion());
        mvc.perform(put("/api/trips/" + TRIP + "/items/" + ITEM).header("Authorization", user())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"note\":\"x\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("STALE_VERSION"));
        mvc.perform(delete("/api/trips/" + TRIP + "/items/" + ITEM).header("Authorization", user())).andExpect(status().isNoContent());
        mvc.perform(delete("/api/trips/" + TRIP).header("Authorization", user())).andExpect(status().isNoContent());
    }

    @Test
    void listingNotFoundIs404() throws Exception {
        when(items.add(any(CurrentUser.class), eq(TRIP), eq(DAY), any())).thenThrow(TripErrors.listingNotFound());
        mvc.perform(post("/api/trips/" + TRIP + "/days/" + DAY + "/items").header("Authorization", user())
                        .contentType(MediaType.APPLICATION_JSON).content(PLACE_INPUT))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("LISTING_NOT_FOUND"));
    }

    @Test
    void providerOutageIs503() throws Exception {
        when(items.add(any(CurrentUser.class), eq(TRIP), eq(DAY), any())).thenThrow(TripErrors.catalogUnavailable());
        mvc.perform(post("/api/trips/" + TRIP + "/days/" + DAY + "/items").header("Authorization", user())
                        .contentType(MediaType.APPLICATION_JSON).content(PLACE_INPUT))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.error").value("DEPENDENCY_UNAVAILABLE"));
    }

    @Test
    void savingAnItineraryIs201AndItsRepeatIs200() throws Exception {
        String body = """
                {"requestId":"%s","title":"Trip","destination":"Đà Lạt","startDate":"2027-01-10","endDate":"2027-01-10",
                 "days":[{"date":"2027-01-10","items":[{"placeId":"%s","plannedStart":"09:00","plannedEnd":"10:30"}]}]}"""
                .formatted(UUID.randomUUID(), UUID.randomUUID());
        when(fromItinerary.save(eq(new CurrentUser(USER, "USER")), any()))
                .thenReturn(new TripFromItineraryService.Saved(detail(), true), new TripFromItineraryService.Saved(detail(), false));

        for (int expected : new int[]{201, 200}) {
            mvc.perform(post("/api/trips/from-itinerary").header("Authorization", user()).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().is(expected)).andExpect(jsonPath("$.id").value(TRIP.toString()));
        }
        mvc.perform(post("/api/trips/from-itinerary").contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
    }
}
