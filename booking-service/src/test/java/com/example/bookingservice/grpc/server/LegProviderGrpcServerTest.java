package com.example.bookingservice.grpc.server;

import com.checkinn.leg.v1.BusSeats;
import com.checkinn.leg.v1.CancelInitiator;
import com.checkinn.leg.v1.CancelOutcome;
import com.checkinn.leg.v1.CancelRequest;
import com.checkinn.leg.v1.CancelResponse;
import com.checkinn.leg.v1.ConfirmOutcome;
import com.checkinn.leg.v1.ConfirmRequest;
import com.checkinn.leg.v1.ConfirmResponse;
import com.checkinn.leg.v1.GuestContact;
import com.checkinn.leg.v1.HoldOutcome;
import com.checkinn.leg.v1.HoldRequest;
import com.checkinn.leg.v1.HoldResponse;
import com.checkinn.leg.v1.HotelRooms;
import com.checkinn.leg.v1.LegItem;
import com.checkinn.leg.v1.LegQuote;
import com.checkinn.leg.v1.QuoteOutcome;
import com.checkinn.leg.v1.QuoteRequest;
import com.checkinn.leg.v1.QuoteResponse;
import com.checkinn.leg.v1.ReleaseOutcome;
import com.checkinn.leg.v1.ReleaseRequest;
import com.checkinn.leg.v1.ReleaseResponse;
import com.example.bookingservice.leg.HotelLegService;
import com.example.bookingservice.leg.LegCommandReceipt;
import com.example.bookingservice.leg.LegCommandReceiptRepository;
import com.example.bookingservice.leg.LegCommandReceipts;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiConsumer;

import static com.example.bookingservice.contract.TestIds.id;
import static com.example.bookingservice.contract.TestIds.wire;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;

class LegProviderGrpcServerTest {

    private static final Instant EXPIRES = Instant.parse("2027-01-10T03:15:00Z");

    private final Map<UUID, LegCommandReceipt> stored = new HashMap<>();
    private HotelLegService legs;
    private LegCommandReceiptRepository receiptRepository;
    private LegProviderGrpcServer grpc;

    @BeforeEach
    void setUp() {
        legs = mock(HotelLegService.class);
        receiptRepository = mock(LegCommandReceiptRepository.class);
        when(receiptRepository.findById(any())).thenAnswer(call -> Optional.ofNullable(stored.get(call.<UUID>getArgument(0))));
        when(receiptRepository.save(any())).thenAnswer(call -> {
            LegCommandReceipt receipt = call.getArgument(0);
            stored.put(receipt.getCommandId(), receipt);
            return receipt;
        });
        grpc = new LegProviderGrpcServer(legs, new LegCommandReceipts(receiptRepository, Clock.systemUTC()),
                new TransactionTemplate(mock(PlatformTransactionManager.class)), com.example.bookingservice.admission.TestAdmission.disabled());
    }

    static final class Capture<T> implements StreamObserver<T> {
        T value;
        Throwable error;

        public void onNext(T value) { this.value = value; }
        public void onError(Throwable error) { this.error = error; }
        public void onCompleted() { }

        Status.Code code() { return Status.fromThrowable(error).getCode(); }
        String description() { return Status.fromThrowable(error).getDescription(); }
    }

    private static <Q, R> Capture<R> call(BiConsumer<Q, StreamObserver<R>> method, Q request) {
        Capture<R> capture = new Capture<>();
        method.accept(request, capture);
        return capture;
    }

    private static LegItem rooms(int quantity) {
        return LegItem.newBuilder().setHotel(HotelRooms.newBuilder().setHotelId(wire("hotel")).setRoomTypeId(wire("room"))
                .setCheckInDate("2027-01-20").setCheckOutDate("2027-01-23").setQuantity(quantity).setAdults(2).setChildren(0)).build();
    }

    private static HoldRequest hold(String commandId, int quantity) {
        LegQuote quote = LegQuote.newBuilder().setUnitPrice(500_000).setTotalPrice(500_000L * 3 * quantity).setCurrency("VND")
                .setPolicyCode("STANDARD_24H_V1").setPolicyVersion(1).setQuoteExpiresAt("2027-01-10T03:10:00Z").build();
        return HoldRequest.newBuilder().setCommandId(commandId).setOrderId(wire("order")).setOrderLegId(wire("leg"))
                .setOwnerUserId(wire("owner")).setItem(rooms(quantity)).setQuote(quote)
                .setContact(GuestContact.newBuilder().setFullName("Nguyen Van A").setEmail("guest@example.test").setPhone("0901234567"))
                .build();
    }

    private void held() {
        doReturn(new HotelLegService.HoldResult(HotelLegService.HoldOutcome.HELD, id("booking"), EXPIRES,
                new HotelLegService.Quote(500_000, 1_500_000, "VND", "STANDARD_24H_V1", 1, EXPIRES))).when(legs).hold(any());
    }

    private LegProviderGrpcServer withAdmission(com.example.bookingservice.admission.InMemoryLockStore store,
                                               PlatformTransactionManager transactions) {
        var admission = new com.example.bookingservice.admission.HoldAdmission(store,
                com.example.bookingservice.resilience.TestBreakers.enabled(),
                new io.micrometer.core.instrument.simple.SimpleMeterRegistry(), true, java.time.Duration.ZERO, java.time.Duration.ofSeconds(10), java.time.Duration.ofSeconds(1));
        return new LegProviderGrpcServer(legs, new LegCommandReceipts(receiptRepository, Clock.systemUTC()),
                new TransactionTemplate(transactions), admission);
    }

    @Test
    void busyRoomTypeIsRetryableUnavailableAndOpensNoTransaction() {
        var store = new com.example.bookingservice.admission.InMemoryLockStore();
        store.tryAcquire("booking:hold-admission:room-type:" + id("room"), "other", java.time.Duration.ofSeconds(30));
        var transactions = mock(PlatformTransactionManager.class);
        held();
        Capture<HoldResponse> busy = call(withAdmission(store, transactions)::hold, hold(wire("command"), 1));
        assertThat(busy.code()).isEqualTo(Status.Code.UNAVAILABLE);
        assertThat(busy.description()).isEqualTo("INVENTORY_BUSY");
        verifyNoInteractions(transactions);
        verify(legs, never()).hold(any());
        assertThat(stored).isEmpty();
    }

    @Test
    void holdTakesTheRoomTypeLockBeforeOpeningTheTransactionAndReleasesItAfter() {
        var store = new com.example.bookingservice.admission.InMemoryLockStore();
        String key = "booking:hold-admission:room-type:" + id("room");
        var transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenAnswer(call -> {
            assertThat(store.holder(key)).as("lock is held before the transaction begins").isNotNull();
            return new org.springframework.transaction.support.SimpleTransactionStatus(true);
        });
        held();
        Capture<HoldResponse> response = call(withAdmission(store, transactions)::hold, hold(wire("command"), 1));
        assertThat(response.error).isNull();
        assertThat(response.value.getOutcome()).isEqualTo(HoldOutcome.HOLD_OUTCOME_HELD);
        verify(transactions).getTransaction(any());
        assertThat(store.holder(key)).isNull();
    }

    @Test
    void retryWithTheSameCommandAfterBusyBehavesLikeAFirstAttempt() {
        var store = new com.example.bookingservice.admission.InMemoryLockStore();
        String key = "booking:hold-admission:room-type:" + id("room");
        store.tryAcquire(key, "other", java.time.Duration.ofSeconds(30));
        held();
        var grpc = withAdmission(store, mock(PlatformTransactionManager.class));
        assertThat(call(grpc::hold, hold(wire("command"), 1)).code()).isEqualTo(Status.Code.UNAVAILABLE);
        store.release(key, "other");
        Capture<HoldResponse> retried = call(grpc::hold, hold(wire("command"), 1));
        assertThat(retried.value.getOutcome()).isEqualTo(HoldOutcome.HOLD_OUTCOME_HELD);
        verify(legs, times(1)).hold(any());
    }

    @Test
    void quoteMapsSellableAndUnsellableOffers() {
        when(legs.quote(any())).thenReturn(Optional.of(new HotelLegService.Quote(500_000, 1_500_000, "VND", "STANDARD_24H_V1", 1, EXPIRES)));
        Capture<QuoteResponse> quoted = call(grpc::quote, QuoteRequest.newBuilder().setItem(rooms(1)).build());
        assertThat(quoted.value.getOutcome()).isEqualTo(QuoteOutcome.QUOTE_OUTCOME_QUOTED);
        assertThat(quoted.value.getQuote().getTotalPrice()).isEqualTo(1_500_000);
        assertThat(quoted.value.getQuote().getQuoteExpiresAt()).isEqualTo(EXPIRES.toString());

        when(legs.quote(any())).thenReturn(Optional.empty());
        assertThat(call(grpc::quote, QuoteRequest.newBuilder().setItem(rooms(1)).build()).value.getOutcome())
                .isEqualTo(QuoteOutcome.QUOTE_OUTCOME_NOT_SELLABLE);
    }

    @Test
    void quoteParsesTheHotelItem() {
        when(legs.quote(any())).thenReturn(Optional.empty());
        call(grpc::quote, QuoteRequest.newBuilder().setItem(rooms(2)).build());
        verify(legs).quote(new HotelLegService.Rooms(id("hotel"), id("room"), LocalDate.of(2027, 1, 20), LocalDate.of(2027, 1, 23), 2, 2, 0));
    }

    @Test
    void nonHotelItemsAndMalformedFieldsAreInvalid() {
        LegItem bus = LegItem.newBuilder().setBus(BusSeats.newBuilder().setDepartureId(wire("departure")).addSeatCodes("A01")).build();
        assertThat(call(grpc::quote, QuoteRequest.newBuilder().setItem(bus).build()).code()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        LegItem badDate = LegItem.newBuilder().setHotel(rooms(1).getHotel().toBuilder().setCheckInDate("20/01/2027")).build();
        assertThat(call(grpc::quote, QuoteRequest.newBuilder().setItem(badDate).build()).code()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(call(grpc::hold, hold("not-a-uuid", 1)).code()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        verify(legs, never()).hold(any());
    }

    @Test
    void retriedHoldReturnsTheOriginalOutcomeWithoutHoldingTwice() {
        held();
        String command = UUID.randomUUID().toString();
        HoldResponse first = call(grpc::hold, hold(command, 1)).value;
        HoldResponse replay = call(grpc::hold, hold(command, 1)).value;

        assertThat(first.getOutcome()).isEqualTo(HoldOutcome.HOLD_OUTCOME_HELD);
        assertThat(first.getHoldRef()).isEqualTo(wire("booking"));
        assertThat(first.getExpiresAt()).isEqualTo(EXPIRES.toString());
        assertThat(replay).isEqualTo(first);
        verify(legs, times(1)).hold(any());
        verify(receiptRepository, times(2)).lockCommand("leg-command:" + command);
    }

    @Test
    void storedBusinessOutcomesReplayToo() {
        when(legs.hold(any())).thenReturn(new HotelLegService.HoldResult(HotelLegService.HoldOutcome.CONFLICT, null, null, null));
        String command = UUID.randomUUID().toString();
        assertThat(call(grpc::hold, hold(command, 1)).value.getOutcome()).isEqualTo(HoldOutcome.HOLD_OUTCOME_CONFLICT);
        held();
        assertThat(call(grpc::hold, hold(command, 1)).value.getOutcome()).isEqualTo(HoldOutcome.HOLD_OUTCOME_CONFLICT);
        verify(legs, times(1)).hold(any());
    }

    @Test
    void reusedCommandIdWithDifferentInputIsAnIdempotencyConflict() {
        held();
        String command = UUID.randomUUID().toString();
        call(grpc::hold, hold(command, 1));

        Capture<HoldResponse> changed = call(grpc::hold, hold(command, 2));
        assertThat(changed.code()).isEqualTo(Status.Code.ALREADY_EXISTS);
        assertThat(changed.description()).isEqualTo("IDEMPOTENCY_CONFLICT");

        Capture<ConfirmResponse> otherOperation = call(grpc::confirm,
                ConfirmRequest.newBuilder().setCommandId(command).setHoldRef(wire("booking")).build());
        assertThat(otherOperation.code()).isEqualTo(Status.Code.ALREADY_EXISTS);
        assertThat(otherOperation.description()).isEqualTo("IDEMPOTENCY_CONFLICT");
        verify(legs, times(1)).hold(any());
        verify(legs, never()).confirm(any(), any(), org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void unavailableDependenciesStoreNoReceiptSoTheSameCommandCanRetry() {
        when(legs.hold(any())).thenThrow(new HotelLegService.Unavailable());
        String command = UUID.randomUUID().toString();
        assertThat(call(grpc::hold, hold(command, 1)).code()).isEqualTo(Status.Code.UNAVAILABLE);
        assertThat(stored).isEmpty();

        held();
        assertThat(call(grpc::hold, hold(command, 1)).value.getOutcome()).isEqualTo(HoldOutcome.HOLD_OUTCOME_HELD);
    }

    @Test
    void secondHoldForTheSameLegIsAFailedPrecondition() {
        when(legs.hold(any())).thenThrow(new HotelLegService.LegAlreadyHeld());
        assertThat(call(grpc::hold, hold(UUID.randomUUID().toString(), 1)).code()).isEqualTo(Status.Code.FAILED_PRECONDITION);
    }

    @Test
    void confirmReleaseAndCancelMapTheirOutcomes() {
        when(legs.confirm(eq(id("booking")), any(), org.mockito.ArgumentMatchers.anyLong())).thenReturn(HotelLegService.ConfirmOutcome.CONFIRMED);
        ConfirmResponse confirmed = call(grpc::confirm, ConfirmRequest.newBuilder().setCommandId(UUID.randomUUID().toString())
                .setHoldRef(wire("booking")).build()).value;
        assertThat(confirmed.getOutcome()).isEqualTo(ConfirmOutcome.CONFIRM_OUTCOME_CONFIRMED);
        assertThat(confirmed.getLegRef()).isEqualTo(wire("booking"));

        when(legs.confirm(eq(id("booking")), any(), org.mockito.ArgumentMatchers.anyLong())).thenReturn(HotelLegService.ConfirmOutcome.HOLD_EXPIRED);
        ConfirmResponse expired = call(grpc::confirm, ConfirmRequest.newBuilder().setCommandId(UUID.randomUUID().toString())
                .setHoldRef(wire("booking")).build()).value;
        assertThat(expired.getOutcome()).isEqualTo(ConfirmOutcome.CONFIRM_OUTCOME_HOLD_EXPIRED);
        assertThat(expired.getLegRef()).isEmpty();

        when(legs.release(id("booking"))).thenReturn(HotelLegService.ReleaseOutcome.ALREADY_CONFIRMED);
        ReleaseResponse released = call(grpc::release, ReleaseRequest.newBuilder().setCommandId(UUID.randomUUID().toString())
                .setHoldRef(wire("booking")).build()).value;
        assertThat(released.getOutcome()).isEqualTo(ReleaseOutcome.RELEASE_OUTCOME_ALREADY_CONFIRMED);
        assertThat(released.getLegRef()).isEqualTo(wire("booking"));

        when(legs.cancel(id("booking"), HotelLegService.Initiator.GUEST)).thenReturn(new HotelLegService.CancelResult(false, 0));
        when(legs.cancel(id("booking"), HotelLegService.Initiator.COMPENSATION)).thenReturn(new HotelLegService.CancelResult(true, 1_500_000));
        CancelResponse guest = call(grpc::cancel, CancelRequest.newBuilder().setCommandId(UUID.randomUUID().toString())
                .setLegRef(wire("booking")).setInitiator(CancelInitiator.CANCEL_INITIATOR_GUEST).build()).value;
        assertThat(guest.getOutcome()).isEqualTo(CancelOutcome.CANCEL_OUTCOME_NOT_CANCELLABLE);
        CancelResponse compensation = call(grpc::cancel, CancelRequest.newBuilder().setCommandId(UUID.randomUUID().toString())
                .setLegRef(wire("booking")).setInitiator(CancelInitiator.CANCEL_INITIATOR_COMPENSATION).build()).value;
        assertThat(compensation.getOutcome()).isEqualTo(CancelOutcome.CANCEL_OUTCOME_CANCELLED);
        assertThat(compensation.getRefundableAmount()).isEqualTo(1_500_000);
    }

    @Test
    void cancelRequiresAnInitiatorAndUnknownLegsAreNotFound() {
        assertThat(call(grpc::cancel, CancelRequest.newBuilder().setCommandId(UUID.randomUUID().toString())
                .setLegRef(wire("booking")).build()).code()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        when(legs.cancel(any(), any())).thenThrow(new HotelLegService.UnknownLeg());
        assertThat(call(grpc::cancel, CancelRequest.newBuilder().setCommandId(UUID.randomUUID().toString())
                .setLegRef(wire("booking")).setInitiator(CancelInitiator.CANCEL_INITIATOR_GUEST).build()).code())
                .isEqualTo(Status.Code.NOT_FOUND);
        assertThat(stored).isEmpty();
    }

    @Test
    void holdPassesOrderAndContactAndRejectsMissingOrMalformedOnes() {
        held();
        call(grpc::hold, hold(UUID.randomUUID().toString(), 1));
        var command = org.mockito.ArgumentCaptor.forClass(HotelLegService.HoldCommand.class);
        verify(legs).hold(command.capture());
        assertThat(command.getValue().orderId()).isEqualTo(id("order"));
        assertThat(command.getValue().contact()).isEqualTo(new HotelLegService.Contact("Nguyen Van A", "guest@example.test", "0901234567"));

        HoldRequest base = hold(UUID.randomUUID().toString(), 1);
        for (HoldRequest invalid : java.util.List.of(
                base.toBuilder().clearContact().build(),
                base.toBuilder().setContact(base.getContact().toBuilder().setFullName(" ")).build(),
                base.toBuilder().setContact(base.getContact().toBuilder().setEmail("")).build(),
                base.toBuilder().setContact(base.getContact().toBuilder().setPhone("call me")).build(),
                base.toBuilder().clearOrderId().build(),
                base.toBuilder().setOrderId("order-1").build())) {
            assertThat(call(grpc::hold, invalid.toBuilder().setCommandId(UUID.randomUUID().toString()).build()).code())
                    .isEqualTo(Status.Code.INVALID_ARGUMENT);
        }
        verify(legs, times(1)).hold(any());
        assertThat(stored).hasSize(1);
    }

    @Test
    void confirmPassesThePaidAmountAndRejectsInvalidOnes() {
        when(legs.confirm(eq(id("booking")), any(), org.mockito.ArgumentMatchers.anyLong())).thenReturn(HotelLegService.ConfirmOutcome.CONFIRMED);
        call(grpc::confirm, ConfirmRequest.newBuilder().setCommandId(UUID.randomUUID().toString()).setHoldRef(wire("booking"))
                .setPaidAmount(1_200_000).build());
        verify(legs).confirm(eq(id("booking")), any(), eq(1_200_000L));

        assertThat(call(grpc::confirm, ConfirmRequest.newBuilder().setCommandId(UUID.randomUUID().toString()).setHoldRef(wire("booking"))
                .setPaidAmount(-1).build()).code()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        when(legs.confirm(eq(id("booking")), any(), eq(9_000_000L))).thenThrow(new HotelLegService.InvalidCommand("too much"));
        assertThat(call(grpc::confirm, ConfirmRequest.newBuilder().setCommandId(UUID.randomUUID().toString()).setHoldRef(wire("booking"))
                .setPaidAmount(9_000_000).build()).code()).isEqualTo(Status.Code.INVALID_ARGUMENT);
    }

    @Test
    void lostCommitsAndStorageFailuresAreRetryableButIntegrityViolationsAreNot() {
        for (RuntimeException unknown : java.util.List.<RuntimeException>of(
                new org.springframework.transaction.TransactionSystemException("commit failed"),
                new org.springframework.transaction.CannotCreateTransactionException("no connection"),
                new org.springframework.orm.jpa.JpaSystemException(new RuntimeException("flush failed")),
                new org.springframework.dao.QueryTimeoutException("timeout"))) {
            org.mockito.Mockito.reset(legs);
            when(legs.confirm(any(), any(), org.mockito.ArgumentMatchers.anyLong())).thenThrow(unknown);
            assertThat(call(grpc::confirm, ConfirmRequest.newBuilder().setCommandId(UUID.randomUUID().toString())
                    .setHoldRef(wire("booking")).build()).code()).as(unknown.getClass().getSimpleName()).isEqualTo(Status.Code.UNAVAILABLE);
        }
        org.mockito.Mockito.reset(legs);
        when(legs.confirm(any(), any(), org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("duplicate"));
        assertThat(call(grpc::confirm, ConfirmRequest.newBuilder().setCommandId(UUID.randomUUID().toString())
                .setHoldRef(wire("booking")).build()).code()).isEqualTo(Status.Code.INTERNAL);
        assertThat(stored).isEmpty();
    }
}
