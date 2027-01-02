package com.example.bookingservice.admission;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.example.bookingservice.booking.controller.BookingController;
import com.example.bookingservice.booking.dto.BookingResponse;
import com.example.bookingservice.booking.service.BookingService;
import com.example.bookingservice.booking.service.CancellationPolicy;
import com.example.bookingservice.resilience.TestBreakers;
import com.example.bookingservice.validation.ValidationAdvice;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class BookingAdmissionEndpointTest {
    private final String roomType = UUID.randomUUID().toString();
    private final String key = HoldAdmission.KEY_PREFIX + roomType;
    private final InMemoryLockStore store = new InMemoryLockStore();
    private final BookingService service = mock(BookingService.class);

    private MockMvc mvc() {
        var admission = new HoldAdmission(store, TestBreakers.enabled(), new SimpleMeterRegistry(), true, Duration.ZERO, Duration.ofSeconds(10), Duration.ofSeconds(5));
        var json = org.springframework.http.converter.json.Jackson2ObjectMapperBuilder.json();
        new com.example.bookingservice.config.ApiJsonConfig().strictIntegerInput().customize(json);
        return MockMvcBuilders.standaloneSetup(new BookingController(service, mock(CancellationPolicy.class), admission))
                .setControllerAdvice(new ValidationAdvice())
                .setMessageConverters(new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter(json.build()))
                .build();
    }

    private String body(String roomTypeId) {
        LocalDate in = LocalDate.now().plusDays(10);
        return """
                {"idempotencyKey":"%s","hotelId":"%s","checkInDate":"%s","checkOutDate":"%s","adults":2,"children":0,
                 "contactName":"Nguyen Van A","contactEmail":"guest@example.test","contactPhone":"0901234567",
                 "items":[{"roomTypeId":"%s","checkInDate":"%s","checkOutDate":"%s","quantity":1,"unitPrice":1000000}]}
                """.formatted(UUID.randomUUID(), UUID.randomUUID(), in, in.plusDays(1), roomTypeId, in, in.plusDays(1));
    }

    private UsernamePasswordAuthenticationToken guest() {
        return new UsernamePasswordAuthenticationToken(UUID.randomUUID().toString(), null, java.util.List.of());
    }

    @Test void busyRoomTypeAnswers429InventoryBusyAndCreatesNothing() throws Exception {
        store.tryAcquire(key, "other", Duration.ofSeconds(30));
        mvc().perform(post("/api/bookings").principal(guest()).contentType("application/json").content(body(roomType)))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "1"))
                .andExpect(jsonPath("$.code").value("INVENTORY_BUSY"))
                .andExpect(jsonPath("$.status").value(429));
        verifyNoInteractions(service);
    }

    @Test void retryAfterBusyIsHandledAsAFirstAttempt() throws Exception {
        store.tryAcquire(key, "other", Duration.ofSeconds(30));
        String request = body(roomType);
        var mvc = mvc();
        mvc.perform(post("/api/bookings").principal(guest()).contentType("application/json").content(request))
                .andExpect(status().isTooManyRequests());
        store.release(key, "other");
        when(service.createBooking(any())).thenAnswer(call -> {
            org.assertj.core.api.Assertions.assertThat(store.holder(key)).isNotNull();
            return BookingResponse.builder().id(UUID.randomUUID()).build();
        });
        mvc.perform(post("/api/bookings").principal(guest()).contentType("application/json").content(request))
                .andExpect(status().isCreated());
        verify(service, times(1)).createBooking(any());
        org.assertj.core.api.Assertions.assertThat(store.holder(key)).isNull();
    }

    @Test void afterOneSoldOutAnswerOtherGuestsGetThe409WithoutReachingTheService() throws Exception {
        when(service.createBooking(any())).thenThrow(new SoldOutException());
        var mvc = mvc();
        for (int guest = 0; guest < 3; guest++) {
            mvc.perform(post("/api/bookings").principal(guest()).contentType("application/json").content(body(roomType)))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.status").value(409));
        }
        verify(service, times(1)).createBooking(any());
        org.assertj.core.api.Assertions.assertThat(store.holder(key)).isNull();
    }

    @Test void grpcCreateBookingMapsBusyToRetryableUnavailable() {
        var status = io.grpc.Status.fromThrowable(com.example.bookingservice.grpc.interceptor.GrpcAccess.error(new InventoryBusyException()));
        org.assertj.core.api.Assertions.assertThat(status.getCode()).isEqualTo(io.grpc.Status.Code.UNAVAILABLE);
        org.assertj.core.api.Assertions.assertThat(status.getDescription()).isEqualTo("INVENTORY_BUSY");
    }

    @Test void invalidRoomTypeSkipsTheLockAndKeepsTheValidationError() throws Exception {
        mvc().perform(post("/api/bookings").principal(guest()).contentType("application/json").content(body("not-a-uuid")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors").isMap());
        org.assertj.core.api.Assertions.assertThat(store.calls).isZero();
        verifyNoInteractions(service);
    }
}
