package com.example.bookingservice.booking.service;
import static com.example.bookingservice.contract.TestIds.*;

import com.example.bookingservice.booking.dto.CreateBookingItemRequest;
import com.example.bookingservice.booking.dto.CreateBookingRequest;
import com.example.bookingservice.booking.entity.Booking;
import com.example.bookingservice.booking.enums.BookingStatus;
import com.example.bookingservice.booking.repository.BookingItemRepository;
import com.example.bookingservice.booking.repository.BookingRepository;
import com.example.bookingservice.integration.hotel.HotelAvailabilityClient;
import com.example.bookingservice.integration.hotel.HotelCatalogClient;
import com.example.bookingservice.integration.hotel.dto.HoldResponse;
import com.example.bookingservice.integration.loyalty.LoyaltyPointsClient;
import com.example.bookingservice.integration.loyalty.LoyaltyPointsDTO;
import com.example.bookingservice.messaging.HotelEventPublisher;
import com.example.bookingservice.payment.repository.PaymentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BookingServiceTest {
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={true,false})
    void recoveryReleasesUnpaidOnsiteNoShowFundsButNeverPaidFunds(boolean paid) {
        var b=Booking.builder().id(id("booking")).userId(id("guest")).status(BookingStatus.NO_SHOW)
                .onsiteReservationStatus("V1_RELEASED").paidAmount(paid ? BigDecimal.TEN : BigDecimal.ZERO).build();
        when(bookingRepository.findById(id("booking"))).thenReturn(Optional.of(b));
        assertThat(bookingService.getLoyaltyBookingState(id("booking"),id("guest"))).isEqualTo(paid ? "ACTIVE" : "CANCELLED");
    }

    private BookingRepository bookingRepository;
    private BookingItemRepository bookingItemRepository;
    private PaymentRepository paymentRepository;
    private HotelAvailabilityClient availabilityClient;
    private HotelEventPublisher eventPublisher;
    private LoyaltyPointsClient loyaltyPointsClient;
    private BookingService bookingService;
    private HotelCatalogClient catalogClient;
    private com.example.bookingservice.payment.refund.RefundRequestService refundRequests;
    private BookingCreationLock creationLock;

    @BeforeEach
    void setUp() {
        bookingRepository = mock(BookingRepository.class);
        bookingItemRepository = mock(BookingItemRepository.class);
        paymentRepository = mock(PaymentRepository.class);
        availabilityClient = mock(HotelAvailabilityClient.class);
        eventPublisher = mock(HotelEventPublisher.class);
        loyaltyPointsClient = mock(LoyaltyPointsClient.class);
        catalogClient = mock(HotelCatalogClient.class);
        refundRequests = mock(com.example.bookingservice.payment.refund.RefundRequestService.class);
        creationLock = mock(BookingCreationLock.class);
        when(creationLock.tryAcquire(any())).thenReturn(true);
        bookingService = new BookingService(
                bookingRepository,
                bookingItemRepository,
                paymentRepository,
                availabilityClient,
                eventPublisher,
                loyaltyPointsClient,
                catalogClient,
                new CancellationPolicy(),
                refundRequests,
                creationLock
        );
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void inventoryFailureDoesNotMarkThePaymentTransactionForRollback(boolean hasHold) {
        var booking = Booking.builder().id(id("booking")).holdId(hasHold ? id("hold") : null).build();
        when(bookingRepository.findById(id("booking"))).thenReturn(Optional.of(booking));
        org.mockito.Mockito.doThrow(new IllegalStateException("Inventory unavailable"))
                .when(availabilityClient).confirmHold(id("hold"));
        var transactions = mock(org.springframework.transaction.PlatformTransactionManager.class);
        var participating = new org.springframework.transaction.support.SimpleTransactionStatus(false);
        when(transactions.getTransaction(any())).thenReturn(participating);
        var proxy = new org.springframework.aop.framework.ProxyFactory(bookingService);
        proxy.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(transactions,
                new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));

        assertThatThrownBy(() -> ((BookingService) proxy.getProxy()).confirmBookingHold(id("booking")))
                .isInstanceOf(BookingService.HoldConfirmationException.class);

        verify(transactions).commit(participating);
        verify(transactions, never()).rollback(any());
        verify(loyaltyPointsClient, never()).usePoints(any());
        verify(bookingRepository, never()).save(any());
    }

    @Test
    void databaseFailureStillMarksThePaymentTransactionForRollback() {
        when(bookingRepository.findById(id("booking")))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("Database unavailable"));
        var transactions = mock(org.springframework.transaction.PlatformTransactionManager.class);
        var participating = new org.springframework.transaction.support.SimpleTransactionStatus(false);
        when(transactions.getTransaction(any())).thenReturn(participating);
        var proxy = new org.springframework.aop.framework.ProxyFactory(bookingService);
        proxy.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(transactions,
                new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));

        assertThatThrownBy(() -> ((BookingService) proxy.getProxy()).confirmBookingHold(id("booking")))
                .isInstanceOf(org.springframework.dao.DataAccessResourceFailureException.class);

        verify(transactions).rollback(participating);
        verify(transactions, never()).commit(any());
    }

    @Test
    void recoveryDoesNotMistakeAnUncommittedCreationForAMissingBooking() {
        when(creationLock.tryAcquire(id("in-flight"))).thenReturn(false);
        assertThat(bookingService.getLoyaltyBookingState(id("in-flight"), id("guest"))).isEqualTo("UNKNOWN");
        verify(bookingRepository, never()).findById(any());
    }

    @Test
    void recoveryLookupDoesNotRevealAnotherUsersBookingOrTreatItAsMissing() {
        var booking = Booking.builder().id(id("booking")).userId(id("guest")).status(BookingStatus.PENDING).build();
        when(bookingRepository.findById(id("booking"))).thenReturn(Optional.of(booking));
        assertThat(bookingService.getLoyaltyBookingState(id("missing"), id("guest"))).isEqualTo("MISSING");
        assertThat(bookingService.getLoyaltyBookingState(id("booking"), id("other"))).isEqualTo("UNKNOWN");
        for (BookingStatus status : BookingStatus.values()) {
            booking.setStatus(status);
            assertThat(bookingService.getLoyaltyBookingState(id("booking"), id("guest")))
                    .isEqualTo(status == BookingStatus.CANCELLED ? "CANCELLED" : "ACTIVE");
        }
    }

    @Test
    void reviewEligibilityRequiresMatchingGuestHotelAndCheckedOutBooking() {
        Booking booking = Booking.builder().id(id("booking")).userId(id("guest")).hotelId(id("hotel"))
                .status(BookingStatus.CHECKED_OUT).build();
        when(bookingRepository.findById(id("booking"))).thenReturn(Optional.of(booking));
        assertThat(bookingService.isReviewEligible(id("missing"), id("guest"), id("hotel"))).isFalse();
        assertThat(bookingService.isReviewEligible(id("booking"), id("other"), id("hotel"))).isFalse();
        assertThat(bookingService.isReviewEligible(id("booking"), id("guest"), id("other"))).isFalse();
        assertThat(bookingService.isReviewEligible(id("booking"), id("guest"), id("hotel"))).isTrue();
        for (BookingStatus status : BookingStatus.values()) {
            booking.setStatus(status);
            assertThat(bookingService.isReviewEligible(id("booking"), id("guest"), id("hotel")))
                    .as("status %s", status).isEqualTo(status == BookingStatus.CHECKED_OUT);
        }
        assertThat(bookingService.isReviewEligible(id(""), id("guest"), id("hotel"))).isFalse();
        assertThat(bookingService.isReviewEligible(id("booking"), id(""), id("hotel"))).isFalse();
        assertThat(bookingService.isReviewEligible(id("booking"), id("guest"), id(""))).isFalse();
    }

    @Test
    void completedStayIsReturnedOnlyForCheckedOutBookings() {
        Booking booking = Booking.builder().id(id("booking")).userId(id("guest")).hotelId(id("hotel"))
                .checkInDate(LocalDate.of(2026, 11, 1)).checkOutDate(LocalDate.of(2026, 11, 3))
                .status(BookingStatus.CHECKED_OUT).build();
        when(bookingRepository.findById(id("booking"))).thenReturn(Optional.of(booking));
        assertThat(bookingService.findCompletedStay(id("booking"))).contains(new BookingService.CompletedStay(
                id("guest"), id("hotel"), LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 3)));
        for (BookingStatus status : BookingStatus.values()) {
            booking.setStatus(status);
            assertThat(bookingService.findCompletedStay(id("booking")).isPresent())
                    .as("status %s", status).isEqualTo(status == BookingStatus.CHECKED_OUT);
        }
        assertThat(bookingService.findCompletedStay(id("missing"))).isEmpty();
        assertThat(bookingService.findCompletedStay(null)).isEmpty();
    }

    @Test
    void createBookingRejectsEmptyItemsBeforeHoldingRooms() {
        CreateBookingRequest request = CreateBookingRequest.builder()
                .hotelId("11111111-1111-4111-8111-111111111111")
                .checkInDate(LocalDate.now().plusDays(1))
                .checkOutDate(LocalDate.now().plusDays(2))
                .items(List.of())
                .build();

        assertThatThrownBy(() -> bookingService.createBooking(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least one item");

        verify(availabilityClient, never()).holdRooms(any());
        verify(bookingRepository, never()).save(any());
    }

    @Test
    void createBookingRejectsMultipleRoomTypesInOneBooking() {
        CreateBookingRequest request = baseBookingRequest(List.of(
                item(UUID.randomUUID().toString(), 1, BigDecimal.valueOf(1_000_000)),
                item(UUID.randomUUID().toString(), 1, BigDecimal.valueOf(1_000_000))
        ));

        assertThatThrownBy(() -> bookingService.createBooking(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("same room type");

        verify(availabilityClient, never()).holdRooms(any());
        verify(bookingRepository, never()).save(any());
    }

    @Test
    void createBookingCapsPointsDiscountAtHalfOfTotalAmount() {
        String roomTypeId = UUID.randomUUID().toString();
        String expiresAt = Instant.now().plusSeconds(900).toString();
        CreateBookingRequest request = baseBookingRequest(List.of(
                item(roomTypeId, 1, BigDecimal.valueOf(1_000_000))
        ));
        request.setPointsToUse(900L);
        request.setAcceptedCancellationPolicyVersion(CancellationPolicy.VERSION);

        LoyaltyPointsDTO points = new LoyaltyPointsDTO();
        points.setAvailablePoints(1_000L);

        when(availabilityClient.holdRooms(any())).thenReturn(new HoldResponse(id("hold-1"), "HELD", expiresAt));
        when(catalogClient.getRoom(roomTypeId)).thenReturn(new HotelCatalogClient.Room(roomTypeId, id("11111111-1111-4111-8111-111111111111"), "Server Room",
                BigDecimal.valueOf(1_000_000), new HotelCatalogClient.Capacity(2, 0), true, 10));
        when(catalogClient.getHotel("11111111-1111-4111-8111-111111111111")).thenReturn(new HotelCatalogClient.Hotel("11111111-1111-4111-8111-111111111111", "Server Hotel", true, "APPROVED"));
        when(loyaltyPointsClient.getLoyaltyPoints(id("user-1"))).thenReturn(points);
        when(loyaltyPointsClient.reserve(any())).thenAnswer(call -> {
            com.example.bookingservice.integration.loyalty.ReservePointsRequestDTO reserve = call.getArgument(0);
            return new com.example.bookingservice.integration.loyalty.PointsReservationDTO(reserve.bookingId(), 500L,
                    new BigDecimal("500000"), new BigDecimal("1000"), reserve.holdExpiresAt(), "HELD");
        });
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> {
            Booking booking = invocation.getArgument(0);
            booking.setId(id("booking-1"));
            return booking;
        });
        when(bookingItemRepository.saveAll(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(paymentRepository.findFirstByBookingIdOrderByCreatedAtDesc(id("booking-1"))).thenReturn(Optional.empty());

        var response = bookingService.createBooking(request);

        assertThat(response.getTotalAmount()).isEqualByComparingTo("500000");
        assertThat(response.getPointsDiscountAmount()).isEqualByComparingTo("500000");
        assertThat(response.getUsedPoints()).isEqualTo(500L);
        assertThat(response.getStatus()).isEqualTo(BookingStatus.PENDING);
        assertThat(response.getHotelName()).isEqualTo("Server Hotel");
        assertThat(response.getItems().get(0).getRoomTypeName()).isEqualTo("Server Room");
        assertThat(response.getItems().get(0).getRatePlanId()).isEqualTo(roomTypeId);
        assertThat(response.getItems().get(0).getUnitPrice()).isEqualByComparingTo("1000000");
        assertThat(response.getCancellationPolicyVersion()).isEqualTo(CancellationPolicy.VERSION);
        assertThat(java.time.Duration.between(response.getFreeCancellationUntil(), response.getCheckInAt()).toHours()).isEqualTo(24);
    }

    @Test
    void acceptedBookingRetryDoesNotHoldInventoryOrRepriceAgain() {
        String room = UUID.randomUUID().toString();
        var request = baseBookingRequest(List.of(item(room, 1, new BigDecimal("1000000"))));
        request.setIdempotencyKey(UUID.randomUUID().toString());
        var existing = Booking.builder().id(id("accepted")).userId(id(request.getUserId())).items(List.of())
                .idempotencyRequestHash(BookingIdempotency.requestHash(request)).build();
        when(bookingRepository.findByIdempotencyKeyHash(any())).thenReturn(Optional.of(existing));
        assertThat(bookingService.createBooking(request).getId()).isEqualTo(id("accepted"));
        org.mockito.Mockito.verifyNoInteractions(availabilityClient, catalogClient, eventPublisher);
        verify(bookingRepository, never()).save(any());
    }

    @Test
    void idempotencyKeyCannotBeReusedForChangedInput() {
        String room = UUID.randomUUID().toString();
        var request = baseBookingRequest(List.of(item(room, 1, new BigDecimal("1000000"))));
        request.setIdempotencyKey(UUID.randomUUID().toString());
        when(bookingRepository.findByIdempotencyKeyHash(any())).thenReturn(Optional.of(Booking.builder()
                .userId(id(request.getUserId())).idempotencyRequestHash("different-input").build()));
        assertThatThrownBy(() -> bookingService.createBooking(request))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        org.mockito.Mockito.verifyNoInteractions(availabilityClient, catalogClient, eventPublisher);
    }

    @Test
    void retiredHoldForAnIdempotencyKeyIsRejectedBeforeBookingOrLoyalty() {
        for (String status : List.of("RELEASED", "EXPIRED", "CANCELLED")) {
            String room = UUID.randomUUID().toString();
            var request = baseBookingRequest(List.of(item(room, 1, new BigDecimal("1000000"))));
            request.setIdempotencyKey(UUID.randomUUID().toString());
            request.setPointsToUse(100L);
            when(availabilityClient.holdRooms(any())).thenReturn(
                    new HoldResponse(id("hold-" + status), status, Instant.now().plusSeconds(900).toString()));
            when(catalogClient.getRoom(room)).thenReturn(new HotelCatalogClient.Room(room, id("11111111-1111-4111-8111-111111111111"), "Server Room",
                    new BigDecimal("1000000"), new HotelCatalogClient.Capacity(2, 0), true, 10));
            when(catalogClient.getHotel("11111111-1111-4111-8111-111111111111")).thenReturn(new HotelCatalogClient.Hotel("11111111-1111-4111-8111-111111111111", "Server Hotel", true, "APPROVED"));

            assertThatThrownBy(() -> bookingService.createBooking(request))
                    .isInstanceOfSatisfying(IdempotencyKeyRetiredException.class, e -> {
                        assertThat(e.getStatusCode().value()).isEqualTo(409);
                        assertThat(IdempotencyKeyRetiredException.CODE).isEqualTo("IDEMPOTENCY_KEY_RETIRED");
                    });
        }
        verify(bookingRepository, never()).save(any());
        verify(loyaltyPointsClient, never()).reserve(any());
        verify(loyaltyPointsClient, never()).refundPoints(any(), any());
        for (String status : List.of("RELEASED", "EXPIRED", "CANCELLED")) {
            verify(availabilityClient).releaseHold(id("hold-" + status));
        }
    }

    @Test
    void retiredHoldWithoutAnIdempotencyKeyKeepsTheGenericConflict() {
        String room = UUID.randomUUID().toString();
        var request = baseBookingRequest(List.of(item(room, 1, new BigDecimal("1000000"))));
        when(availabilityClient.holdRooms(any())).thenReturn(
                new HoldResponse(id("hold-r"), "RELEASED", Instant.now().plusSeconds(900).toString()));
        when(catalogClient.getRoom(room)).thenReturn(new HotelCatalogClient.Room(room, id("11111111-1111-4111-8111-111111111111"), "Server Room",
                new BigDecimal("1000000"), new HotelCatalogClient.Capacity(2, 0), true, 10));
        when(catalogClient.getHotel("11111111-1111-4111-8111-111111111111")).thenReturn(new HotelCatalogClient.Hotel("11111111-1111-4111-8111-111111111111", "Server Hotel", true, "APPROVED"));
        assertThatThrownBy(() -> bookingService.createBooking(request))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        e -> assertThat(e).isNotInstanceOf(IdempotencyKeyRetiredException.class));
    }

    @Test
    @org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
    void soldOutHoldIsLoggedWithoutAStackTrace(org.springframework.boot.test.system.CapturedOutput output) {
        assertHoldFailure(org.springframework.web.client.HttpClientErrorException.create(
                org.springframework.http.HttpStatus.CONFLICT, "Conflict", new org.springframework.http.HttpHeaders(), new byte[0], null), 409);
        assertThat(output).contains("Inventory refused the hold").doesNotContain("Failed to hold rooms", "HttpClientErrorException", "\tat ");
    }

    @Test
    @org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
    void unexpectedHoldFailureKeepsItsStackTrace(org.springframework.boot.test.system.CapturedOutput output) {
        assertHoldFailure(new org.springframework.web.client.ResourceAccessException("timed out"), 503);
        assertThat(output).contains("Failed to hold rooms", "ResourceAccessException", "\tat ");
    }

    @Test
    void onlyInsufficientInventoryIsReportedAsSoldOut() {
        assertThat(holdFailure(hotelConflict("{\"code\":\"INSUFFICIENT_INVENTORY\",\"message\":\"Not enough rooms\"}")))
                .isInstanceOf(com.example.bookingservice.admission.SoldOutException.class);
        assertThat(holdFailure(hotelConflict("{\"code\":\"INVENTORY_APPROVAL_REQUIRED\",\"message\":\"Review\"}")))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
                .isNotInstanceOf(com.example.bookingservice.admission.SoldOutException.class);
    }

    @Test
    void alreadyCreatedFollowsTheIdempotencyKey() {
        var request = baseBookingRequest(List.of(item(UUID.randomUUID().toString(), 1, BigDecimal.ONE)));
        request.setIdempotencyKey(null);
        assertThat(bookingService.alreadyCreated(request)).isFalse();
        request.setIdempotencyKey(UUID.randomUUID().toString());
        assertThat(bookingService.alreadyCreated(request)).isFalse();
        when(bookingRepository.findByIdempotencyKeyHash(BookingIdempotency.keyHash(request)))
                .thenReturn(java.util.Optional.of(new com.example.bookingservice.booking.entity.Booking()));
        assertThat(bookingService.alreadyCreated(request)).isTrue();
    }

    private static RuntimeException hotelConflict(String body) {
        return org.springframework.web.client.HttpClientErrorException.create(org.springframework.http.HttpStatus.CONFLICT, "Conflict",
                new org.springframework.http.HttpHeaders(), body.getBytes(java.nio.charset.StandardCharsets.UTF_8), null);
    }

    private void assertHoldFailure(RuntimeException failure, int status) {
        assertThat(holdFailure(failure)).isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                e -> assertThat(e.getStatusCode().value()).isEqualTo(status));
    }

    private Throwable holdFailure(RuntimeException failure) {
        String room = UUID.randomUUID().toString();
        String hotel = "11111111-1111-4111-8111-111111111111";
        when(catalogClient.getRoom(room)).thenReturn(new HotelCatalogClient.Room(room, id(hotel), "Server Room",
                new BigDecimal("1000000"), new HotelCatalogClient.Capacity(2, 0), true, 10));
        when(catalogClient.getHotel(hotel)).thenReturn(new HotelCatalogClient.Hotel(hotel, "Server Hotel", true, "APPROVED"));
        org.mockito.Mockito.doThrow(failure).when(availabilityClient).holdRooms(any());
        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(() ->
                bookingService.createBooking(baseBookingRequest(List.of(item(room, 1, new BigDecimal("1000000"))))));
        verify(bookingRepository, never()).save(any());
        return thrown;
    }

    @Test
    void guestBookingListMarksOrderBackedBookingsWithTheirOrderOnly() throws Exception {
        var orderId = id("order-1");
        var standalone = Booking.builder().id(id("standalone")).userId(id("guest")).status(BookingStatus.CONFIRMED)
                .items(List.of()).build();
        var legacy = Booking.builder().id(id("legacy")).userId(id("guest")).status(BookingStatus.CONFIRMED)
                .items(List.of()).build();
        legacy.setBookingMode(null);
        var orderBacked = Booking.builder().id(id("order-backed")).userId(id("guest")).status(BookingStatus.CONFIRMED)
                .bookingMode(com.example.bookingservice.booking.enums.BookingMode.ORDER_BACKED).orderId(orderId)
                .items(List.of()).build();
        when(bookingRepository.findByUserId(id("guest"))).thenReturn(List.of(standalone, legacy, orderBacked));
        when(bookingRepository.findById(id("order-backed"))).thenReturn(Optional.of(orderBacked));

        var mapper = new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules();
        var list = mapper.readTree(mapper.writeValueAsString(bookingService.getUserBookings(id("guest"))));
        var detail = mapper.readTree(mapper.writeValueAsString(bookingService.getBooking(id("order-backed"))));

        assertThat(list.get(0).get("bookingMode").asText()).isEqualTo("STANDALONE");
        assertThat(list.get(0).get("orderId").isNull()).isTrue();
        assertThat(list.get(1).get("bookingMode").asText()).isEqualTo("STANDALONE");
        assertThat(list.get(1).get("orderId").isNull()).isTrue();
        assertThat(list.get(2).get("bookingMode").asText()).isEqualTo("ORDER_BACKED");
        assertThat(list.get(2).get("orderId").asText()).isEqualTo(orderId.toString());
        assertThat(detail.get("bookingMode").asText()).isEqualTo("ORDER_BACKED");
        assertThat(detail.get("orderId").asText()).isEqualTo(orderId.toString());
        for (var node : List.of(list.get(2), detail)) {
            assertThat(node.has("legRef")).isFalse();
            assertThat(node.has("commandId")).isFalse();
        }
    }

    @Test
    void bookingResponseSerializesHoldExpiryAsAnAbsoluteInstantInAnyServerZone() throws Exception {
        var originalZone = java.util.TimeZone.getDefault();
        try {
            var expiry = Instant.parse("2027-01-10T03:15:00Z");
            for (String zone : List.of("UTC", "Asia/Ho_Chi_Minh")) {
                java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(zone));
                var booking = pendingHold();
                booking.setItems(List.of());
                booking.setHoldExpiresAt(LocalDateTime.ofInstant(expiry, java.time.ZoneId.systemDefault()));
                var response = bookingService.getBooking(id("booking-1"));
                var mapper = new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules()
                        .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
                assertThat(mapper.readTree(mapper.writeValueAsString(response)).get("holdExpiresAt").asText())
                        .isEqualTo(expiry.toString());
            }
        } finally {
            java.util.TimeZone.setDefault(originalZone);
        }
    }

    @Test
    void emptyDiscoveryCacheDoesNotBecomeAnInvalidHold() {
        var booking = pendingHold();
        when(availabilityClient.getHold(id("hold-1"))).thenThrow(new IllegalArgumentException("Service Instance cannot be null"));
        assertThatThrownBy(() -> bookingService.ensureActiveHold(id("booking-1")))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(503));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        verify(bookingRepository, never()).save(any());
    }

    @Test
    void holdLookupTimeoutIsUnavailableWithoutCancellingOrPublishing() {
        var booking = pendingHold();
        when(availabilityClient.getHold(id("hold-1"))).thenThrow(new org.springframework.web.client.ResourceAccessException("timeout"));
        assertThatThrownBy(() -> bookingService.ensureActiveHold(id("booking-1")))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(503));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        verify(bookingRepository, never()).save(any());
        org.mockito.Mockito.verifyNoInteractions(eventPublisher);
        verify(availabilityClient, never()).releaseHold(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.NullAndEmptySource
    @org.junit.jupiter.params.provider.ValueSource(strings = {"invalid-deadline", "2026-11-05T12:00:00"})
    void malformedHoldExpiryDoesNotGrantAnotherFifteenMinutes(String expiry) {
        var booking = pendingHold();
        when(availabilityClient.getHold(id("hold-1"))).thenReturn(new HoldResponse(id("hold-1"), "HELD", expiry));
        assertThatThrownBy(() -> bookingService.ensureActiveHold(id("booking-1")))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(503));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        verify(bookingRepository, never()).save(any());
        org.mockito.Mockito.verifyNoInteractions(eventPublisher);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"RELEASED", "EXPIRED", "CANCELLED", "CONFIRMED"})
    void authoritativeInactiveHoldBlocksPaymentWithoutPartialCancellation(String status) {
        var booking = pendingHold();
        when(availabilityClient.getHold(id("hold-1"))).thenReturn(new HoldResponse(id("hold-1"), status, Instant.now().plusSeconds(600).toString()));
        assertThatThrownBy(() -> bookingService.ensureActiveHold(id("booking-1")))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(409));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        verify(bookingRepository, never()).save(any());
        org.mockito.Mockito.verifyNoInteractions(eventPublisher);
    }

    @Test
    void missingOrMismatchedOrUnknownHoldResponseFailsClosed() {
        var booking = pendingHold();
        for (var response : java.util.Arrays.asList(null,
                new HoldResponse(id("other-hold"), "HELD", Instant.now().plusSeconds(600).toString()),
                new HoldResponse(id("hold-1"), "UNKNOWN", Instant.now().plusSeconds(600).toString()))) {
            when(availabilityClient.getHold(id("hold-1"))).thenReturn(response);
            assertThatThrownBy(() -> bookingService.ensureActiveHold(id("booking-1")))
                    .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode().value()).isEqualTo(503));
        }
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        verify(bookingRepository, never()).save(any());
    }

    @Test
    void activeAuthoritativeHoldAllowsPaymentWithoutRewritingItsDeadline() {
        var booking = pendingHold();
        var deadline = booking.getHoldExpiresAt();
        when(availabilityClient.getHold(id("hold-1"))).thenReturn(new HoldResponse(id("hold-1"), "HELD", Instant.now().plusSeconds(600).toString()));
        assertThat(bookingService.ensureActiveHold(id("booking-1"))).isSameAs(booking);
        assertThat(booking.getHoldExpiresAt()).isEqualTo(deadline);
        verify(bookingRepository, never()).save(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.NullAndEmptySource
    @org.junit.jupiter.params.provider.ValueSource(strings = {"invalid-deadline", "2026-11-05T12:00:00"})
    void bookingWithoutPointsAlsoRequiresAnActualInventoryDeadline(String expiry) {
        String room = UUID.randomUUID().toString();
        stubCatalog(room, "11111111-1111-4111-8111-111111111111", 2, true);
        when(availabilityClient.holdRooms(any())).thenReturn(new HoldResponse(id("hold-1"), "HELD", expiry));
        var request = baseBookingRequest(List.of(item(room, 1, new BigDecimal("1000000"))));
        assertThatThrownBy(() -> bookingService.createBooking(request))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(503));
        verify(bookingRepository, never()).save(any());
        verify(availabilityClient).releaseHold(id("hold-1"));
        org.mockito.Mockito.verifyNoInteractions(eventPublisher);
    }

    private Booking pendingHold() {
        var booking = Booking.builder().id(id("booking-1")).status(BookingStatus.PENDING_PAYMENT)
                .paidAmount(BigDecimal.ZERO).holdId(id("hold-1"))
                .holdExpiresAt(LocalDateTime.now().plusMinutes(10)).build();
        when(bookingRepository.findById(id("booking-1"))).thenReturn(Optional.of(booking));
        return booking;
    }

    @Test
    void expiredHoldRejectsPaymentWithoutPublishingARolledBackCancellation() {
        Booking booking = Booking.builder()
                .id(id("booking-1"))
                .userId(id("user-1"))
                .hotelId(id("11111111-1111-4111-8111-111111111111"))
                .hotelName("Tripto")
                .checkInDate(LocalDate.now().plusDays(1))
                .checkOutDate(LocalDate.now().plusDays(2))
                .status(BookingStatus.PENDING_PAYMENT)
                .totalAmount(BigDecimal.valueOf(1_000_000))
                .paidAmount(BigDecimal.ZERO)
                .holdId(id("hold-1"))
                .holdExpiresAt(LocalDateTime.now().minusMinutes(1))
                .items(List.of())
                .build();

        when(bookingRepository.findById(id("booking-1"))).thenReturn(Optional.of(booking));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));

        assertThatThrownBy(() -> bookingService.ensureActiveHold(id("booking-1")))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(409));

        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING_PAYMENT);
        verify(availabilityClient, never()).releaseHold(id("hold-1"));
        verify(bookingRepository, never()).save(any());
        org.mockito.Mockito.verifyNoInteractions(eventPublisher);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"", " ", "not-an-email"})
    void invalidContactEmailNeverCreatesInventoryOrOtherEffects(String email) {
        var request=baseBookingRequest(List.of(item(UUID.randomUUID().toString(),1,BigDecimal.TEN)));
        request.setContactEmail(email);
        assertThatThrownBy(() -> bookingService.createBooking(request)).isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verifyNoInteractions(bookingRepository,bookingItemRepository,paymentRepository,availabilityClient,eventPublisher,loyaltyPointsClient,catalogClient);
    }

    @Test void missingContactNameNeverReachesInventory() {
        var request=baseBookingRequest(List.of(item(UUID.randomUUID().toString(),1,BigDecimal.TEN)));
        request.setContactName(null);
        assertThatThrownBy(() -> bookingService.createBooking(request)).isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verifyNoInteractions(bookingRepository,availabilityClient,catalogClient);
    }

    @Test void storageBoundContactInputNeverCreatesAConnectionOrHold() {
        var request=baseBookingRequest(List.of(item(UUID.randomUUID().toString(),1,BigDecimal.TEN)));
        request.setContactName("x".repeat(256));
        assertThatThrownBy(() -> bookingService.createBooking(request)).isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verifyNoInteractions(bookingRepository,availabilityClient,catalogClient);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={false,true})
    void adminReviewCanRetryCancelledInventoryAfterItsReferenceWasReconciled(boolean onsite) {
        var booking=Booking.builder().id(id("booking-1")).status(BookingStatus.CANCELLED).holdId(id("reconciled-original-hold"))
            .loyaltyStatus("REVERSED").paidAmount(BigDecimal.TEN)
            .paidReservationStatus(onsite?null:"V1_REVIEW_REQUIRED")
            .onsiteReservationStatus(onsite?"V1_REVIEW_REQUIRED":null).build();
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        bookingService.cancelBooking(id("booking-1"),id("customer"));
        assertThat(onsite?booking.getOnsiteReservationStatus():booking.getPaidReservationStatus()).isEqualTo("V1_REVIEW_REQUIRED");
        bookingService.cancelBookingReviewed(id("booking-1"),id("admin"),"Original inventory reference verified");
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(booking.getInventoryReviewedBy()).isEqualTo(id("admin"));
        assertThat(booking.getInventoryReviewReason()).isEqualTo("Original inventory reference verified");
        assertThat(booking.getInventoryReviewedAt()).isNotNull();
        assertThat(onsite?booking.getOnsiteReservationStatus():booking.getPaidReservationStatus()).isEqualTo("V1_PENDING");
        org.mockito.Mockito.verifyNoInteractions(availabilityClient,paymentRepository);
    }

    private CreateBookingRequest baseBookingRequest(List<CreateBookingItemRequest> items) {
        return CreateBookingRequest.builder()
                .userId(wire("user-1"))
                .hotelId("11111111-1111-4111-8111-111111111111")
                .hotelName("Tripto Hotel")
                .checkInDate(LocalDate.now().plusDays(1))
                .checkOutDate(LocalDate.now().plusDays(2))
                .adults(2)
                .children(0)
                .contactName("RTM Customer")
                .contactEmail("rtm@example.com")
                .contactPhone("912345678")
                .items(items)
                .build();
    }

    /** F-9B-3: same limits as Hotel search; rejected before any catalog read, hold or write. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"31,1,2,0,checkOutDate", "1,21,2,0,items", "1,1,41,0,adults", "1,1,2,41,children"})
    void stayAndGuestLimitsAreRejectedBeforeAnyExternalEffect(int nights, int rooms, int adults, int children, String field) {
        var in = new CancellationPolicy().today().plusDays(1);
        var line = item(UUID.randomUUID().toString(), rooms, BigDecimal.valueOf(1_000_000));
        line.setCheckInDate(in); line.setCheckOutDate(in.plusDays(nights));
        var request = baseBookingRequest(List.of(line));
        request.setCheckInDate(in); request.setCheckOutDate(in.plusDays(nights)); request.setAdults(adults); request.setChildren(children);
        assertThatThrownBy(() -> bookingService.createBooking(request))
                .isInstanceOfSatisfying(com.example.bookingservice.validation.InputValidation.InvalidInput.class,
                        e -> assertThat(e.getFieldErrors()).containsKey(field));
        org.mockito.Mockito.verifyNoInteractions(catalogClient, availabilityClient);
        verify(bookingRepository, never()).save(any());
    }

    @Test void limitBoundariesAreAcceptedByInputValidation() {
        var in = new CancellationPolicy().today().plusDays(1);
        var line = item(UUID.randomUUID().toString(), 20, BigDecimal.valueOf(1_000_000));
        line.setCheckInDate(in); line.setCheckOutDate(in.plusDays(30));
        var request = baseBookingRequest(List.of(line));
        request.setCheckInDate(in); request.setCheckOutDate(in.plusDays(30)); request.setAdults(40); request.setChildren(40);
        // Passes input validation and reaches the catalog (which is not stubbed here), never an InvalidInput.
        assertThatThrownBy(() -> bookingService.createBooking(request))
                .isNotInstanceOf(com.example.bookingservice.validation.InputValidation.InvalidInput.class);
        verify(catalogClient).getRoom(line.getRoomTypeId());
    }

    @Test void nonPositiveRoomQuantityIsRejectedBeforeHoldingInventory() {
        var request = baseBookingRequest(List.of(item(UUID.randomUUID().toString(), 0, BigDecimal.TEN)));
        assertThatThrownBy(() -> bookingService.createBooking(request)).isInstanceOf(IllegalArgumentException.class);
        verify(availabilityClient, never()).holdRooms(any());
    }

    @Test void inconsistentItemDatesAreRejectedBeforeHoldingInventory() {
        var room = item(UUID.randomUUID().toString(), 1, BigDecimal.TEN);
        room.setCheckOutDate(LocalDate.now().plusDays(5));
        var request = baseBookingRequest(List.of(room));
        assertThatThrownBy(() -> bookingService.createBooking(request)).isInstanceOf(IllegalArgumentException.class);
        verify(availabilityClient, never()).holdRooms(any());
    }

    @Test void unsupportedVoucherIsRejectedBeforeHoldingInventory() {
        var request = baseBookingRequest(List.of(item(UUID.randomUUID().toString(), 1, BigDecimal.TEN)));
        request.setVoucherCode("TEST-VOUCHER");
        assertThatThrownBy(() -> bookingService.createBooking(request)).isInstanceOf(IllegalArgumentException.class);
        verify(availabilityClient, never()).holdRooms(any());
    }

    @Test void negativePriceIsRejectedBeforeHoldingInventory() {
        var request = baseBookingRequest(List.of(item(UUID.randomUUID().toString(), 1, BigDecimal.ONE.negate())));
        assertThatThrownBy(() -> bookingService.createBooking(request)).isInstanceOf(IllegalArgumentException.class);
        verify(availabilityClient, never()).holdRooms(any());
    }

    @Test void changedCatalogPriceIsRejectedBeforeHoldingInventory() {
        String id = UUID.randomUUID().toString();
        var request = baseBookingRequest(List.of(item(id, 1, BigDecimal.ONE)));
        stubCatalog(id, "11111111-1111-4111-8111-111111111111", 2, true);
        assertThatThrownBy(() -> bookingService.createBooking(request)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("price has changed");
        verify(availabilityClient, never()).holdRooms(any());
    }

    @Test void roomFromAnotherHotelIsRejectedBeforeHoldingInventory() {
        String id = UUID.randomUUID().toString();
        stubCatalog(id, "different-hotel", 2, true);
        var request = baseBookingRequest(List.of(item(id, 1, new BigDecimal("1000000"))));
        assertThatThrownBy(() -> bookingService.createBooking(request)).isInstanceOf(IllegalArgumentException.class);
        verify(availabilityClient, never()).holdRooms(any());
    }

    @Test void oneRoomCannotUseCapacityOfTenPhysicalRooms() {
        String id = UUID.randomUUID().toString();
        stubCatalog(id, "11111111-1111-4111-8111-111111111111", 2, true);
        var request = baseBookingRequest(List.of(item(id, 1, new BigDecimal("1000000"))));
        request.setAdults(4);
        assertThatThrownBy(() -> bookingService.createBooking(request)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("capacity");
        verify(availabilityClient, never()).holdRooms(any());
    }

    @Test void inactiveHotelOfferIsRejectedBeforeHoldingInventory() {
        String id = UUID.randomUUID().toString();
        stubCatalog(id, "11111111-1111-4111-8111-111111111111", 2, false);
        var request = baseBookingRequest(List.of(item(id, 1, new BigDecimal("1000000"))));
        assertThatThrownBy(() -> bookingService.createBooking(request)).isInstanceOf(IllegalArgumentException.class);
        verify(availabilityClient, never()).holdRooms(any());
    }

    private void stubCatalog(String id, String hotelId, int adults, boolean active) {
        when(catalogClient.getRoom(id)).thenReturn(new HotelCatalogClient.Room(id, id(hotelId), "Server Room",
                new BigDecimal("1000000"), new HotelCatalogClient.Capacity(adults, 0), active, 10));
        when(catalogClient.getHotel("11111111-1111-4111-8111-111111111111")).thenReturn(new HotelCatalogClient.Hotel("11111111-1111-4111-8111-111111111111", "Server Hotel", active, "APPROVED"));
    }

    @Test void eligibleCancellationCreatesRefundRequestAndReleasesInventoryOnce() {
        Booking booking = cancellationFixture(true);
        bookingService.cancelBooking(id("booking-1"), id("customer-1"));
        bookingService.cancelBooking(id("booking-1"), id("customer-1"));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(booking.getPaidAmount()).isEqualByComparingTo("1000000");
        verify(availabilityClient).cancelReservation(id("hold-1"));
        verify(refundRequests).request(id("payment-1"), id("customer-1"), "BOOKING_CANCELLED_STANDARD_24H");
        verify(paymentRepository, never()).save(any());
    }
    @Test void cancellationRefundsTheAppliedReceiptNotALaterUnappliedDuplicate() {
        cancellationFixture(true);
        var duplicate = com.example.bookingservice.payment.entity.Payment.builder().id(id("payment-2")).bookingId(id("booking-1"))
                .amount(new BigDecimal("1000000")).status(com.example.bookingservice.payment.enums.PaymentStatus.COMPLETED).unapplied(true).build();
        var applied = com.example.bookingservice.payment.entity.Payment.builder().id(id("payment-1")).bookingId(id("booking-1"))
                .amount(new BigDecimal("1000000")).status(com.example.bookingservice.payment.enums.PaymentStatus.COMPLETED).build();
        when(paymentRepository.findFirstByBookingIdOrderByCreatedAtDesc(id("booking-1"))).thenReturn(Optional.of(duplicate));
        when(paymentRepository.findFirstByBookingIdAndUnappliedFalseOrderByCreatedAtDesc(id("booking-1"))).thenReturn(Optional.of(applied));
        bookingService.cancelBooking(id("booking-1"), id("customer-1"));
        verify(refundRequests).request(id("payment-1"), id("customer-1"), "BOOKING_CANCELLED_STANDARD_24H");
        verify(refundRequests, never()).request(org.mockito.ArgumentMatchers.eq(id("payment-2")), any(), any());
    }
    @Test void legacyPaidBookingRequiresReviewInsteadOfRetroactivePolicy() {
        Booking booking = cancellationFixture(true); booking.setCancellationPolicyVersion(null);
        assertThatThrownBy(() -> bookingService.cancelBooking(id("booking-1"), id("customer-1")))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        verifyNoCancellationSideEffects();
    }
    @Test void latePaidCancellationRequiresReview() {
        Booking booking = cancellationFixture(true); booking.setFreeCancellationUntil(Instant.now().minusSeconds(1));
        assertThatThrownBy(() -> bookingService.cancelBooking(id("booking-1"), id("customer-1")))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        verifyNoCancellationSideEffects();
    }
    @Test void administratorReviewedCancellationCanHandleHotelUnableToSupplyRoom() {
        Booking booking = cancellationFixture(true); booking.setFreeCancellationUntil(Instant.now().minusSeconds(1));
        bookingService.cancelBookingReviewed(id("booking-1"), id("administrator-1"), "HOTEL_UNAVAILABLE");
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        verify(refundRequests).request(id("payment-1"), id("administrator-1"), "HOTEL_UNAVAILABLE");
    }
    @Test void inventoryFailureDoesNotClaimCancellationSucceeded() {
        Booking booking = cancellationFixture(false);
        org.mockito.Mockito.doThrow(new IllegalStateException("Inventory unavailable")).when(availabilityClient).cancelReservation(id("hold-1"));
        assertThatThrownBy(() -> bookingService.cancelBooking(id("booking-1"), id("customer-1")))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.PENDING);
        verify(bookingRepository, never()).save(any());
        verify(eventPublisher, never()).publishBookingStatus(any());
    }
    private static final LocalDate STAY_TODAY = LocalDate.of(2026, 6, 5);

    private BookingService serviceOn(LocalDate today) {
        var clock = java.time.Clock.fixed(today.atTime(10, 0).atZone(CancellationPolicy.ZONE).toInstant(), java.time.ZoneOffset.UTC);
        return new BookingService(bookingRepository, bookingItemRepository, paymentRepository, availabilityClient, eventPublisher,
                loyaltyPointsClient, catalogClient, new CancellationPolicy(clock), refundRequests, creationLock);
    }

    private Booking stay(BookingStatus status, LocalDate checkIn, LocalDate checkOut, boolean payAtHotel) {
        Booking booking = Booking.builder().id(id("stay")).userId(id("guest")).hotelId(id("hotel")).status(status)
                .checkInDate(checkIn).checkOutDate(checkOut).paidAmount(payAtHotel ? BigDecimal.ZERO : BigDecimal.TEN)
                .onsiteReservationStatus(payAtHotel ? "V1_CONFIRMED" : null).items(new java.util.ArrayList<>()).build();
        when(bookingRepository.findByIdForUpdate(id("stay"))).thenReturn(Optional.of(booking));
        when(bookingRepository.save(any(Booking.class))).thenAnswer(invocation -> invocation.getArgument(0));
        return booking;
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "CONFIRMED,CHECKED_IN,0,2,true", "CONFIRMED,CHECKED_IN,-1,1,true",
            "CONFIRMED,CHECKED_IN,1,3,false", "CONFIRMED,CHECKED_IN,-2,0,false", "CONFIRMED,CHECKED_IN,-3,-1,false",
            "CHECKED_IN,CHECKED_OUT,0,2,true", "CHECKED_IN,CHECKED_OUT,-2,-1,true", "CHECKED_IN,CHECKED_OUT,1,2,false",
            "CONFIRMED,NO_SHOW,0,2,true", "CONFIRMED,NO_SHOW,-1,1,true", "CONFIRMED,NO_SHOW,1,2,false"})
    void stayTransitionsFollowTheArrivalAndDepartureDates(BookingStatus from, BookingStatus to, int checkInOffset, int checkOutOffset,
                                                         boolean allowed) {
        for (boolean payAtHotel : new boolean[]{false, true}) {
            Booking booking = stay(from, STAY_TODAY.plusDays(checkInOffset), STAY_TODAY.plusDays(checkOutOffset), payAtHotel);
            if (allowed) {
                serviceOn(STAY_TODAY).updateBookingStatus(id("stay"), to);
                assertThat(booking.getStatus()).isEqualTo(to);
            } else {
                String reason = checkInOffset > 0 ? StayTransitionRefusedException.BEFORE_ARRIVAL : StayTransitionRefusedException.AFTER_DEPARTURE;
                assertThatThrownBy(() -> serviceOn(STAY_TODAY).updateBookingStatus(id("stay"), to))
                        .isInstanceOfSatisfying(StayTransitionRefusedException.class, ex -> assertThat(ex.getReasonCode()).isEqualTo(reason));
                assertThat(booking.getStatus()).isEqualTo(from);
                assertThat(booking.getOnsiteReservationStatus()).isEqualTo(payAtHotel ? "V1_CONFIRMED" : null);
            }
        }
    }

    @Test void prepaidAndPayAtHotelNoShowBeforeArrivalAreRefusedWithoutSideEffects() {
        for (boolean payAtHotel : new boolean[]{false, true}) {
            Booking booking = stay(BookingStatus.CONFIRMED, STAY_TODAY.plusDays(1), STAY_TODAY.plusDays(2), payAtHotel);
            assertThatThrownBy(() -> serviceOn(STAY_TODAY).updateBookingStatus(id("stay"), BookingStatus.NO_SHOW))
                    .isInstanceOfSatisfying(StayTransitionRefusedException.class,
                            ex -> assertThat(ex.getReasonCode()).isEqualTo(StayTransitionRefusedException.BEFORE_ARRIVAL));
            assertThat(booking.getStatus()).isEqualTo(BookingStatus.CONFIRMED);
        }
        verify(bookingRepository, never()).save(any());
        verify(eventPublisher, never()).publishBookingStatus(any());
        verifyNoInteractions(paymentRepository);
    }

    @Test void payAtHotelNoShowOnArrivalDayReleasesInventoryAndCancelsTheOnsitePayment() {
        Booking booking = stay(BookingStatus.CONFIRMED, STAY_TODAY, STAY_TODAY.plusDays(1), true);
        var payment = com.example.bookingservice.payment.entity.Payment.builder().id(id("payment")).bookingId(id("stay"))
                .status(com.example.bookingservice.payment.enums.PaymentStatus.ONSITE_PENDING).build();
        when(paymentRepository.findFirstByBookingIdOrderByCreatedAtDesc(id("stay"))).thenReturn(Optional.of(payment));
        serviceOn(STAY_TODAY).updateBookingStatus(id("stay"), BookingStatus.NO_SHOW);
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.NO_SHOW);
        assertThat(booking.getOnsiteReservationStatus()).isEqualTo("V1_PENDING");
        assertThat(payment.getStatus()).isEqualTo(com.example.bookingservice.payment.enums.PaymentStatus.CANCELLED);
        assertThat(booking.getLoyaltyStatus()).isEqualTo("PENDING");
    }

    @Test void genericStatusEndpointCannotBypassPaymentConfirmation() {
        cancellationFixture(false);
        assertThatThrownBy(() -> bookingService.updateBookingStatus(id("booking-1"), BookingStatus.CONFIRMED))
                .isInstanceOf(IllegalArgumentException.class);
        verify(bookingRepository, never()).save(any());
    }
    @Test void databaseFailureAfterHoldTriggersInventoryCompensation() {
        String room = UUID.randomUUID().toString();
        stubCatalog(room, "11111111-1111-4111-8111-111111111111", 2, true);
        when(availabilityClient.holdRooms(any())).thenReturn(new HoldResponse(id("hold-1"), "HELD", Instant.now().plusSeconds(900).toString()));
        when(bookingRepository.save(any())).thenThrow(new IllegalStateException("Test database failure"));
        var request = baseBookingRequest(List.of(item(room, 1, new BigDecimal("1000000"))));
        assertThatThrownBy(() -> bookingService.createBooking(request)).isInstanceOf(IllegalStateException.class)
                .hasMessage("Test database failure");
        verify(availabilityClient).releaseHold(id("hold-1"));
        verify(eventPublisher, never()).publishBookingStatus(any());
    }

    @Test void settlementQueuesDurableIntentWithoutRemoteEffectsBeforePaymentCommit() {
        Booking booking = Booking.builder().id(id("booking-1")).userId(id("customer-1")).build();
        bookingService.settleLoyaltyPoints(booking);
        assertThat(booking.getLoyaltyStatus()).isEqualTo("PENDING");
        assertThat(booking.getLoyaltyNextAttemptAt()).isNotNull();
        assertThat(booking.getEarnedPoints()).isNull();
        verify(bookingRepository).save(booking);
        org.mockito.Mockito.verifyNoInteractions(loyaltyPointsClient);
        booking.setLoyaltyStatus("SETTLED");
        bookingService.settleLoyaltyPoints(booking);
        org.mockito.Mockito.verify(bookingRepository, org.mockito.Mockito.times(1)).save(booking);
    }

    @Test void cancellationReversesRedemptionEvenWithoutLocalEarnMarkerAndRetriesSafely() {
        Booking booking = cancellationFixture(false); booking.setUsedPoints(10L);
        bookingService.cancelBooking(id("booking-1"), id("customer-1"));
        bookingService.cancelBooking(id("booking-1"), id("customer-1"));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(booking.getLoyaltyStatus()).isEqualTo("PENDING");
        org.mockito.Mockito.verifyNoInteractions(loyaltyPointsClient);
        verify(availabilityClient).cancelReservation(id("hold-1"));
        verify(eventPublisher).publishBookingStatus(any());
    }

    @Test void cancellationPersistsReversalIntentWithoutCallingUnavailableLoyaltyBeforeCommit() {
        Booking booking = cancellationFixture(false);
        bookingService.cancelBooking(id("booking-1"), id("customer-1"));
        assertThat(booking.getStatus()).isEqualTo(BookingStatus.CANCELLED);
        assertThat(booking.getLoyaltyStatus()).isEqualTo("PENDING");
        org.mockito.Mockito.verifyNoInteractions(loyaltyPointsClient);
    }

    @Test void reserveUnknownOutcomeReleasesInventoryAndRequestsPointCompensation() {
        String room = UUID.randomUUID().toString();
        stubCatalog(room, "11111111-1111-4111-8111-111111111111", 2, true);
        when(availabilityClient.holdRooms(any())).thenReturn(new HoldResponse(id("hold-1"), "HELD", Instant.now().plusSeconds(900).toString()));
        when(bookingRepository.save(any())).thenAnswer(call -> {
            Booking booking = call.getArgument(0); booking.setId(id("booking-1")); return booking;
        });
        when(loyaltyPointsClient.reserve(any())).thenThrow(new IllegalStateException("Unavailable"));
        var request = baseBookingRequest(List.of(item(room, 1, new BigDecimal("1000000"))));
        request.setPointsToUse(100L);
        assertThatThrownBy(() -> bookingService.createBooking(request)).isInstanceOfSatisfying(
                org.springframework.web.server.ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(503));
        verify(availabilityClient).releaseHold(id("hold-1"));
        verify(loyaltyPointsClient).refundPoints(id("user-1"), id("booking-1"));
        verify(eventPublisher, never()).publishBookingStatus(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void invalidReceiptOrFailureAfterReserveCompensatesBothResources(boolean invalidReceipt) {
        String room = UUID.randomUUID().toString();
        stubCatalog(room, "11111111-1111-4111-8111-111111111111", 2, true);
        when(availabilityClient.holdRooms(any())).thenReturn(new HoldResponse(id("hold-1"), "HELD", Instant.now().plusSeconds(900).toString()));
        when(bookingRepository.save(any())).thenAnswer(call -> { Booking booking = call.getArgument(0); booking.setId(id("booking-1")); return booking; });
        when(loyaltyPointsClient.reserve(any())).thenAnswer(call -> {
            com.example.bookingservice.integration.loyalty.ReservePointsRequestDTO request = call.getArgument(0);
            return new com.example.bookingservice.integration.loyalty.PointsReservationDTO(invalidReceipt ? id("wrong-booking") : request.bookingId(),
                    100L, new BigDecimal("50000"), new BigDecimal("500"), request.holdExpiresAt(), "HELD");
        });
        if (!invalidReceipt) when(bookingItemRepository.saveAll(any())).thenThrow(new IllegalStateException("Test database failure"));
        var request = baseBookingRequest(List.of(item(room, 1, new BigDecimal("1000000")))); request.setPointsToUse(100L);
        assertThatThrownBy(() -> bookingService.createBooking(request)).isInstanceOf(RuntimeException.class);
        verify(loyaltyPointsClient).refundPoints(id("user-1"), id("booking-1"));
        verify(availabilityClient).releaseHold(id("hold-1"));
        verify(eventPublisher, never()).publishBookingStatus(any());
    }

    @Test void openCatalogBreakerFailsFastWithoutHoldingOrSaving() {
        String room = UUID.randomUUID().toString();
        when(catalogClient.getRoom(room)).thenThrow(new com.example.bookingservice.resilience.CircuitOpenException(
                "hotel-catalog", java.time.Duration.ofSeconds(15)).toResponse());
        var request = baseBookingRequest(List.of(item(room, 1, new BigDecimal("1000000"))));
        assertThatThrownBy(() -> bookingService.createBooking(request)).isInstanceOfSatisfying(
                com.example.bookingservice.resilience.DependencyUnavailableException.class,
                error -> assertThat(error.getHeaders().getFirst("Retry-After")).isEqualTo("15"));
        verify(availabilityClient, never()).holdRooms(any());
        verify(bookingRepository, never()).save(any());
        verifyNoInteractions(loyaltyPointsClient);
    }

    @Test void openInventoryBreakerAnswersRetryAfterAndCreatesNothing() {
        String room = UUID.randomUUID().toString();
        stubCatalog(room, "11111111-1111-4111-8111-111111111111", 2, true);
        when(availabilityClient.holdRooms(any())).thenThrow(new com.example.bookingservice.resilience.CircuitOpenException(
                "hotel-inventory", java.time.Duration.ofSeconds(15)));
        var request = baseBookingRequest(List.of(item(room, 1, new BigDecimal("1000000"))));
        request.setPointsToUse(100L);
        assertThatThrownBy(() -> bookingService.createBooking(request)).isInstanceOfSatisfying(
                com.example.bookingservice.resilience.DependencyUnavailableException.class, error -> {
                    assertThat(error.getStatusCode().value()).isEqualTo(503);
                    assertThat(error.getHeaders().getFirst("Retry-After")).isEqualTo("15");
                });
        verify(bookingRepository, never()).save(any());
        verify(availabilityClient, never()).releaseHold(any());
        verifyNoInteractions(loyaltyPointsClient);
    }

    @Test void openLoyaltyBreakerReleasesTheHoldButDoesNotRefundPointsThatWereNeverReserved() {
        String room = UUID.randomUUID().toString();
        stubCatalog(room, "11111111-1111-4111-8111-111111111111", 2, true);
        when(availabilityClient.holdRooms(any())).thenReturn(new HoldResponse(id("hold-1"), "HELD", Instant.now().plusSeconds(900).toString()));
        when(bookingRepository.save(any())).thenAnswer(call -> { Booking booking = call.getArgument(0); booking.setId(id("booking-1")); return booking; });
        var request = feign.Request.create(feign.Request.HttpMethod.POST, "http://user-service/api/loyalty-points/reserve",
                java.util.Map.of(), null, java.nio.charset.StandardCharsets.UTF_8, null);
        when(loyaltyPointsClient.reserve(any())).thenThrow(new feign.RetryableException(-1, "open", feign.Request.HttpMethod.POST,
                new com.example.bookingservice.resilience.CircuitOpenException("user-loyalty", java.time.Duration.ofSeconds(15)),
                (Long) null, request));
        var booking = baseBookingRequest(List.of(item(room, 1, new BigDecimal("1000000"))));
        booking.setPointsToUse(100L);
        assertThatThrownBy(() -> bookingService.createBooking(booking)).isInstanceOfSatisfying(
                com.example.bookingservice.resilience.DependencyUnavailableException.class,
                error -> assertThat(error.getHeaders().getFirst("Retry-After")).isEqualTo("15"));
        verify(availabilityClient).releaseHold(id("hold-1"));
        verify(loyaltyPointsClient, never()).refundPoints(any(), any());
    }

    @Test void bookingWithoutPointsSucceedsWhileOnlyTheLoyaltyBreakerIsOpen() {
        String room = UUID.randomUUID().toString();
        stubCatalog(room, "11111111-1111-4111-8111-111111111111", 2, true);
        when(availabilityClient.holdRooms(any())).thenReturn(new HoldResponse(id("hold-1"), "HELD", Instant.now().plusSeconds(900).toString()));
        when(bookingRepository.save(any())).thenAnswer(call -> { Booking booking = call.getArgument(0); booking.setId(id("booking-1")); return booking; });
        when(bookingItemRepository.saveAll(any())).thenAnswer(call -> call.getArgument(0));
        when(loyaltyPointsClient.reserve(any())).thenThrow(new IllegalStateException("must not be called"));
        var response = bookingService.createBooking(baseBookingRequest(List.of(item(room, 1, new BigDecimal("1000000")))));
        assertThat(response.getStatus()).isEqualTo(BookingStatus.PENDING);
        verify(loyaltyPointsClient, never()).reserve(any());
    }

    @Test void pointsReserveRequiresAnActualInventoryDeadlineRatherThanFallbackMinutes() {
        String room = UUID.randomUUID().toString();
        stubCatalog(room, "11111111-1111-4111-8111-111111111111", 2, true);
        when(availabilityClient.holdRooms(any())).thenReturn(new HoldResponse(id("hold-1"), "HELD", "invalid-deadline"));
        when(bookingRepository.save(any())).thenAnswer(call -> { Booking booking = call.getArgument(0); booking.setId(id("booking-1")); return booking; });
        var request = baseBookingRequest(List.of(item(room, 1, new BigDecimal("1000000")))); request.setPointsToUse(100L);
        assertThatThrownBy(() -> bookingService.createBooking(request)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        verify(loyaltyPointsClient, never()).reserve(any());
        verify(availabilityClient).releaseHold(id("hold-1"));
    }
    private Booking cancellationFixture(boolean paid) {
        Booking booking = Booking.builder().id(id("booking-1")).userId(id("customer-1")).hotelId(id("11111111-1111-4111-8111-111111111111"))
                .checkInDate(LocalDate.now().plusDays(3)).checkOutDate(LocalDate.now().plusDays(4))
                .paidAmount(paid ? new BigDecimal("1000000") : BigDecimal.ZERO).holdId(id("hold-1"))
                .totalAmount(new BigDecimal("1000000")).status(paid ? BookingStatus.CONFIRMED : BookingStatus.PENDING).items(List.of()).build();
        new CancellationPolicy().snapshot(booking, CancellationPolicy.VERSION);
        when(bookingRepository.findByIdForUpdate(id("booking-1"))).thenReturn(Optional.of(booking));
        when(bookingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        var payment = com.example.bookingservice.payment.entity.Payment.builder().id(id("payment-1")).bookingId(id("booking-1"))
                .amount(new BigDecimal("1000000")).status(paid ? com.example.bookingservice.payment.enums.PaymentStatus.COMPLETED
                        : com.example.bookingservice.payment.enums.PaymentStatus.ONSITE_PENDING).build();
        when(paymentRepository.findFirstByBookingIdOrderByCreatedAtDesc(id("booking-1"))).thenReturn(Optional.of(payment));
        return booking;
    }
    private void verifyNoCancellationSideEffects() {
        org.mockito.Mockito.verifyNoInteractions(availabilityClient, refundRequests);
        verify(bookingRepository, never()).save(any());
    }

    private CreateBookingItemRequest item(String roomTypeId, int quantity, BigDecimal unitPrice) {
        return CreateBookingItemRequest.builder()
                .roomTypeId(roomTypeId)
                .roomTypeName("RTM Room")
                .checkInDate(LocalDate.now().plusDays(1))
                .checkOutDate(LocalDate.now().plusDays(2))
                .quantity(quantity)
                .unitPrice(unitPrice)
                .guestName("RTM Customer")
                .build();
    }
}
