package com.example.transportservice.grpc;

import com.checkinn.leg.v1.BusSeats;
import com.checkinn.leg.v1.CancelInitiator;
import com.checkinn.leg.v1.CancelRequest;
import com.checkinn.leg.v1.CancelResponse;
import com.checkinn.leg.v1.ConfirmOutcome;
import com.checkinn.leg.v1.ConfirmRequest;
import com.checkinn.leg.v1.ConfirmResponse;
import com.checkinn.leg.v1.HoldOutcome;
import com.checkinn.leg.v1.HoldRequest;
import com.checkinn.leg.v1.HoldResponse;
import com.checkinn.leg.v1.LegItem;
import com.checkinn.leg.v1.QuoteOutcome;
import com.checkinn.leg.v1.QuoteRequest;
import com.checkinn.leg.v1.QuoteResponse;
import com.checkinn.leg.v1.ReleaseOutcome;
import com.checkinn.leg.v1.ReleaseRequest;
import com.checkinn.leg.v1.ReleaseResponse;
import com.checkinn.leg.v1.TourSlots;
import com.example.transportservice.service.CommandReceipts;
import com.example.transportservice.support.TransportDatabase;
import com.example.transportservice.support.TransportDatabase.Fixture;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.UUID;
import java.util.function.BiConsumer;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class LegProviderIdempotencyTest {

    private TransportDatabase db;
    private LegProviderGrpcService grpc;
    private Fixture trip;

    @BeforeEach
    void setUp() throws Exception {
        db = new TransportDatabase();
        grpc = new LegProviderGrpcService(db.inventory(), new CommandReceipts(db.jdbc), db.tx);
        trip = db.departure("APPROVED", 300_000, Duration.ofDays(2));
    }

    static final class Capture<T> implements StreamObserver<T> {
        T value;
        Throwable error;

        public void onNext(T value) { this.value = value; }
        public void onError(Throwable error) { this.error = error; }
        public void onCompleted() { }
    }

    private static <Q, R> Capture<R> call(BiConsumer<Q, StreamObserver<R>> method, Q request) {
        Capture<R> capture = new Capture<>();
        method.accept(request, capture);
        return capture;
    }

    private LegItem seats(String... codes) {
        return LegItem.newBuilder().setBus(BusSeats.newBuilder().setDepartureId(trip.departureId().toString()).addAllSeatCodes(java.util.List.of(codes))).build();
    }

    private HoldRequest holdRequest(String commandId, String... codes) {
        QuoteResponse quote = call(grpc::quote, QuoteRequest.newBuilder().setItem(seats(codes)).build()).value;
        assertThat(quote.getOutcome()).isEqualTo(QuoteOutcome.QUOTE_OUTCOME_QUOTED);
        return HoldRequest.newBuilder().setCommandId(commandId).setOrderLegId(UUID.randomUUID().toString())
                .setOwnerUserId(UUID.randomUUID().toString()).setItem(seats(codes)).setQuote(quote.getQuote()).build();
    }

    @Test
    void retriedHoldReturnsTheOriginalResultWithoutHoldingTwice() {
        String command = UUID.randomUUID().toString();
        HoldRequest request = holdRequest(command, "A01", "A02");
        HoldResponse first = call(grpc::hold, request).value;
        HoldResponse retry = call(grpc::hold, request).value;
        assertThat(first.getOutcome()).isEqualTo(HoldOutcome.HOLD_OUTCOME_HELD);
        assertThat(retry).isEqualTo(first);
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM seat_holds", Integer.class)).isEqualTo(1);
    }

    @Test
    void reusedCommandIdWithDifferentInputIsAnIdempotencyConflict() {
        String command = UUID.randomUUID().toString();
        call(grpc::hold, holdRequest(command, "A01"));
        Capture<HoldResponse> reused = call(grpc::hold, holdRequest(command, "A03"));
        assertThat(Status.fromThrowable(reused.error).getCode()).isEqualTo(Status.Code.ALREADY_EXISTS);
        assertThat(Status.fromThrowable(reused.error).getDescription()).isEqualTo("IDEMPOTENCY_CONFLICT");
    }

    @Test
    void businessRejectionIsATypedOutcomeNotAnError() {
        call(grpc::hold, holdRequest(UUID.randomUUID().toString(), "A05"));
        Capture<HoldResponse> taken = call(grpc::hold, holdRequest(UUID.randomUUID().toString(), "A05"));
        assertThat(taken.error).isNull();
        assertThat(taken.value.getOutcome()).isEqualTo(HoldOutcome.HOLD_OUTCOME_CONFLICT);
    }

    @Test
    void retriedConfirmAndCancelAreReplayed() {
        HoldResponse held = call(grpc::hold, holdRequest(UUID.randomUUID().toString(), "A07")).value;
        ConfirmRequest confirm = ConfirmRequest.newBuilder().setCommandId(UUID.randomUUID().toString()).setHoldRef(held.getHoldRef()).build();
        ConfirmResponse confirmed = call(grpc::confirm, confirm).value;
        assertThat(confirmed.getOutcome()).isEqualTo(ConfirmOutcome.CONFIRM_OUTCOME_CONFIRMED);
        assertThat(call(grpc::confirm, confirm).value).isEqualTo(confirmed);

        CancelRequest cancel = CancelRequest.newBuilder().setCommandId(UUID.randomUUID().toString()).setLegRef(confirmed.getLegRef())
                .setInitiator(CancelInitiator.CANCEL_INITIATOR_GUEST).build();
        CancelResponse cancelled = call(grpc::cancel, cancel).value;
        assertThat(cancelled.getRefundableAmount()).isEqualTo(300_000);
        assertThat(call(grpc::cancel, cancel).value).isEqualTo(cancelled);
    }

    @Test
    void releaseAfterAnUnseenConfirmPointsTheCallerToCancel() {
        HoldResponse held = call(grpc::hold, holdRequest(UUID.randomUUID().toString(), "A09")).value;
        call(grpc::confirm, ConfirmRequest.newBuilder().setCommandId(UUID.randomUUID().toString()).setHoldRef(held.getHoldRef()).build());

        Capture<ReleaseResponse> release = call(grpc::release,
                ReleaseRequest.newBuilder().setCommandId(UUID.randomUUID().toString()).setHoldRef(held.getHoldRef()).build());
        assertThat(release.error).isNull();
        assertThat(release.value.getOutcome()).isEqualTo(ReleaseOutcome.RELEASE_OUTCOME_ALREADY_CONFIRMED);

        CancelResponse cancelled = call(grpc::cancel, CancelRequest.newBuilder().setCommandId(UUID.randomUUID().toString())
                .setLegRef(release.value.getLegRef()).setInitiator(CancelInitiator.CANCEL_INITIATOR_COMPENSATION).build()).value;
        assertThat(cancelled.getRefundableAmount()).isEqualTo(300_000);
    }

    @Test
    void wrongItemTypeAndMalformedIdsAreInvalidArguments() {
        var tour = LegItem.newBuilder().setTour(TourSlots.newBuilder().setDepartureId(UUID.randomUUID().toString()).setSlots(1)).build();
        Capture<QuoteResponse> wrongType = call(grpc::quote, QuoteRequest.newBuilder().setItem(tour).build());
        assertThat(Status.fromThrowable(wrongType.error).getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        Capture<ConfirmResponse> malformed = call(grpc::confirm, ConfirmRequest.newBuilder().setCommandId("not-a-uuid").build());
        assertThat(Status.fromThrowable(malformed.error).getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
    }
}
