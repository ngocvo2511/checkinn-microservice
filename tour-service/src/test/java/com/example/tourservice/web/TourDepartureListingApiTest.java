package com.example.tourservice.web;

import com.example.tourservice.config.SecurityConfig;
import com.example.tourservice.security.TokenRevocationService;
import com.example.tourservice.service.PublicTourService;
import com.example.tourservice.service.SlotInventoryService;
import com.example.tourservice.service.TourCatalogService;
import com.example.tourservice.web.dto.TourDtos.PublicTour;
import com.example.tourservice.web.dto.TourDtos.TourDepartureListing;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = PublicTourController.class,
        properties = {"jwt.secret=" + TourApiSecurityTest.SECRET, "spring.cloud.discovery.enabled=false",
                "eureka.client.enabled=false", "spring.boot.admin.client.enabled=false"})
@Import({SecurityConfig.class, ApiExceptionHandler.class})
class TourDepartureListingApiTest {

    @Autowired MockMvc mvc;
    @MockBean TokenRevocationService revocations;
    @MockBean TourCatalogService catalog;
    @MockBean SlotInventoryService inventory;
    @MockBean PublicTourService publicTours;

    @Test
    void anonymousCallersReadASellableDepartureWithoutOperatorInternals() throws Exception {
        UUID departure = UUID.randomUUID(), tour = UUID.randomUUID();
        when(publicTours.departure(departure)).thenReturn(new TourDepartureListing(departure, tour, "Chinh phục Fansipan",
                "Sapa Trek", LocalDate.of(2027, 2, 1), 2, 1_200_000, "VND", 4, List.of("https://img.example/1.jpg")));

        mvc.perform(get("/api/tours/departures/" + departure))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.departureId").value(departure.toString()))
                .andExpect(jsonPath("$.tourId").value(tour.toString()))
                .andExpect(jsonPath("$.title").value("Chinh phục Fansipan"))
                .andExpect(jsonPath("$.operatorName").value("Sapa Trek"))
                .andExpect(jsonPath("$.startDate").value("2027-02-01"))
                .andExpect(jsonPath("$.durationDays").value(2))
                .andExpect(jsonPath("$.price").value(1_200_000))
                .andExpect(jsonPath("$.currency").value("VND"))
                .andExpect(jsonPath("$.remainingSeats").value(4))
                .andExpect(jsonPath("$.imageUrls[0]").value("https://img.example/1.jpg"))
                .andExpect(jsonPath("$.operatorId").doesNotExist())
                .andExpect(jsonPath("$.capacity").doesNotExist())
                .andExpect(jsonPath("$.status").doesNotExist());
        verify(publicTours, never()).tour(any());
    }

    @Test
    void unpublishedClosedOrUnknownDeparturesAreNotFound() throws Exception {
        when(publicTours.departure(any())).thenThrow(ApiException.notFound());
        mvc.perform(get("/api/tours/departures/" + UUID.randomUUID())).andExpect(status().isNotFound());
    }

    @Test
    void departurePathDoesNotShadowTheTourRead() throws Exception {
        UUID tour = UUID.randomUUID();
        when(publicTours.tour(tour)).thenReturn(mock(PublicTour.class));
        mvc.perform(get("/api/tours/" + tour)).andExpect(status().isOk());
        verify(publicTours).tour(tour);
        verify(publicTours, never()).departure(any());
    }

    @Test
    void malformedDepartureIdIsRejectedBeforeTheService() throws Exception {
        mvc.perform(get("/api/tours/departures/not-a-uuid")).andExpect(status().is4xxClientError());
        verifyNoInteractions(publicTours);
    }
}
