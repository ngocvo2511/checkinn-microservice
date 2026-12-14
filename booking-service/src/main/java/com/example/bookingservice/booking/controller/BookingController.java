package com.example.bookingservice.booking.controller;

import static com.example.bookingservice.contract.UuidContract.*;
import com.example.bookingservice.booking.dto.BookingResponse;
import com.example.bookingservice.booking.dto.CreateBookingRequest;
import com.example.bookingservice.booking.enums.BookingStatus;
import com.example.bookingservice.booking.service.BookingService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/bookings")
@RequiredArgsConstructor
@Slf4j
public class BookingController {

    private final BookingService bookingService;
    private final com.example.bookingservice.booking.service.CancellationPolicy cancellationPolicy;
    private final com.example.bookingservice.admission.HoldAdmission admission;

    @GetMapping("/cancellation-policy")
    public com.example.bookingservice.booking.service.CancellationPolicy.Details cancellationPolicy() {
        return cancellationPolicy.details();
    }

    public record CancellationReview(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 1000) String reason) {}
    @PostMapping("/{id}/cancel-reviewed")
    @PreAuthorize("@bookingAccess.isAdmin(authentication)")
    public ResponseEntity<?> cancelReviewed(@PathVariable java.util.UUID id, @jakarta.validation.Valid @RequestBody CancellationReview review, Authentication actor) {
        try {
            bookingService.cancelBookingReviewed(id, required(actor.getName()), review.reason());
            return ResponseEntity.noContent().build();
        } catch (IllegalArgumentException ex) {
            return com.example.bookingservice.api.ApiErrorSupport.rejected("Booking cannot be cancelled in its current state");
        }
    }

    @PostMapping
    @PreAuthorize("@bookingAccess.canCreate(authentication, #request.userId)")
    public ResponseEntity<?> createBooking(@jakarta.validation.Valid @RequestBody CreateBookingRequest request, Authentication actor) {
        request.setUserId(actor.getName());
        try {
            log.info("[CREATE_BOOKING] Request received - userId: {}, hotelId: {}, checkIn: {}, checkOut: {}",
                request.getUserId(), request.getHotelId(), request.getCheckInDate(), request.getCheckOutDate());
            BookingResponse booking = admission.withRoomType(roomTypeOf(request), () -> bookingService.createBooking(request));
            log.info("[CREATE_BOOKING] Booking created - bookingId: {}, userId: {}, hotelId: {}",
                booking.getId(), booking.getUserId(), booking.getHotelId());
            return ResponseEntity.status(HttpStatus.CREATED).body(booking);
        } catch (com.example.bookingservice.validation.InputValidation.InvalidInput e) {
            throw e;
        } catch (IllegalArgumentException e) {
            log.error("Validation error creating booking: {}", e.getMessage(), e);
            Map<String, String> error = new HashMap<>();
            error.put("error", "Validation Error");
            error.put("message", e.getMessage());
            return ResponseEntity.badRequest().body(error);
        } catch (org.springframework.web.server.ResponseStatusException
                 | org.springframework.dao.DataAccessResourceFailureException
                 | org.springframework.dao.TransientDataAccessResourceException
                 | org.springframework.transaction.CannotCreateTransactionException e) {
            throw e; // advice: status-specific / 503 DEPENDENCY_UNAVAILABLE
        } catch (Exception e) {
            var error=com.example.bookingservice.api.ApiErrorSupport.body(500,"/api/bookings",null);
            log.error("Booking creation failed - type: {}, requestId: {}",e.getClass().getSimpleName(),error.get("requestId"));
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(error);
        }
    }

    private static String roomTypeOf(CreateBookingRequest request) {
        return request.getItems() == null || request.getItems().isEmpty() || request.getItems().get(0) == null
                ? null : request.getItems().get(0).getRoomTypeId();
    }

    @GetMapping("/{id}")
    @PreAuthorize("@bookingAccess.canRead(authentication, #id)")
    public ResponseEntity<?> getBooking(@PathVariable java.util.UUID id) {
        try {
            log.info("[GET_BOOKING] Request received - bookingId: {}", id);
            BookingResponse booking = bookingService.getBooking(id);
            log.info("[GET_BOOKING] Booking fetched - bookingId: {}, status: {}", booking.getId(), booking.getStatus());
            return ResponseEntity.ok(booking);
        } catch (IllegalArgumentException e) {
            log.warn("[GET_BOOKING] Booking not found - bookingId: {}", id);
            return com.example.bookingservice.api.ApiErrorSupport.respond(404, "Booking not found");
        }
    }

    @GetMapping("/user/{userId}")
    @PreAuthorize("@bookingAccess.canListUser(authentication, #userId)")
    public ResponseEntity<List<BookingResponse>> getUserBookings(@PathVariable java.util.UUID userId) {
        log.info("[GET_USER_BOOKINGS] Request received - userId: {}", userId);
        List<BookingResponse> bookings = bookingService.getUserBookings(userId);
        log.info("[GET_USER_BOOKINGS] Returning {} bookings for userId: {}", bookings.size(), userId);
        return ResponseEntity.ok(bookings);
    }

    @GetMapping("/hotel/{hotelId}")
    @PreAuthorize("@bookingAccess.canManageHotel(authentication, #hotelId)")
    public ResponseEntity<List<BookingResponse>> getHotelBookings(@PathVariable java.util.UUID hotelId) {
        log.info("[GET_HOTEL_BOOKINGS] Request received - hotelId: {}", hotelId);
        List<BookingResponse> bookings = bookingService.getHotelBookings(hotelId);
        log.info("[GET_HOTEL_BOOKINGS] Returning {} bookings for hotelId: {}", bookings.size(), hotelId);
        return ResponseEntity.ok(bookings);
    }

    @PutMapping("/{id}/status")
    @PreAuthorize("@bookingAccess.canManage(authentication, #id)")
    public ResponseEntity<?> updateBookingStatus(
            @PathVariable java.util.UUID id,
            @RequestParam BookingStatus status) {
        try {
            log.info("[UPDATE_BOOKING_STATUS] Request received - bookingId: {}, status: {}", id, status);
            BookingResponse booking = bookingService.updateBookingStatus(id, status);
            log.info("[UPDATE_BOOKING_STATUS] Updated - bookingId: {}, status: {}", booking.getId(), booking.getStatus());
            return ResponseEntity.ok(booking);
        } catch (com.example.bookingservice.booking.service.StayTransitionRefusedException e) {
            log.warn("[UPDATE_BOOKING_STATUS] Refused by stay dates - bookingId: {}, status: {}, reason: {}", id, status, e.getReasonCode());
            return com.example.bookingservice.api.ApiErrorSupport.rejected("Booking status cannot be changed", e.getReasonCode());
        } catch (IllegalArgumentException e) {
            log.warn("[UPDATE_BOOKING_STATUS] Bad request - bookingId: {}, status: {}", id, status);
            return com.example.bookingservice.api.ApiErrorSupport.rejected("Booking status cannot be changed");
        }
    }

    /** Read-only: what DELETE /api/bookings/{id} would decide now. Same permission as cancelling. */
    @GetMapping("/{id}/cancellation-preview")
    @PreAuthorize("@bookingAccess.canCancel(authentication, #id)")
    public ResponseEntity<?> cancellationPreview(@PathVariable java.util.UUID id) {
        try {
            return ResponseEntity.ok().header("Cache-Control", "no-store").body(bookingService.previewCancellation(id));
        } catch (IllegalArgumentException e) {
            return com.example.bookingservice.api.ApiErrorSupport.respond(404, "Booking not found");
        }
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("@bookingAccess.canCancel(authentication, #id)")
    public ResponseEntity<?> cancelBooking(@PathVariable java.util.UUID id, Authentication actor) {
        try {
            log.info("[CANCEL_BOOKING] Request received - bookingId: {}", id);
            bookingService.cancelBooking(id, required(actor.getName()));
            log.info("[CANCEL_BOOKING] Cancelled - bookingId: {}", id);
            return ResponseEntity.noContent().build();
        } catch (IllegalArgumentException e) {
            log.warn("[CANCEL_BOOKING] Bad request - bookingId: {}", id);
            return com.example.bookingservice.api.ApiErrorSupport.rejected("Booking cannot be cancelled in its current state");
        }
    }

    @GetMapping("/count/total")
    public ResponseEntity<Long> getTotalBookingsCount() {
        log.info("[COUNT_TOTAL] Request received");
        long count = bookingService.getTotalBookingsCount();
        log.info("[COUNT_TOTAL] Total bookings: {}", count);
        return ResponseEntity.ok(count);
    }

    @GetMapping("/count/today")
    public ResponseEntity<Long> getTodayBookingsCount() {
        log.info("[COUNT_TODAY] Request received");
        long count = bookingService.getTodayBookingsCount();
        log.info("[COUNT_TODAY] Today's bookings: {}", count);
        return ResponseEntity.ok(count);
    }
}
