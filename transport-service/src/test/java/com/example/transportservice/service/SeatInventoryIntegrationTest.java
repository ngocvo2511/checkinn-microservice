package com.example.transportservice.service;

import com.example.transportservice.security.Actor;
import com.example.transportservice.service.SeatInventoryService.CancelOutcome;
import com.example.transportservice.service.SeatInventoryService.ConfirmOutcome;
import com.example.transportservice.service.SeatInventoryService.HoldCommand;
import com.example.transportservice.service.SeatInventoryService.HoldOutcome;
import com.example.transportservice.service.SeatInventoryService.HoldResult;
import com.example.transportservice.service.SeatInventoryService.Initiator;
import com.example.transportservice.service.SeatInventoryService.Quote;
import com.example.transportservice.support.TransportDatabase;
import com.example.transportservice.support.TransportDatabase.Fixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class SeatInventoryIntegrationTest {

    private TransportDatabase db;
    private SeatInventoryService inventory;
    private Fixture trip;

    @BeforeEach
    void setUp() throws Exception {
        db = new TransportDatabase();
        inventory = db.inventory();
        trip = db.departure("APPROVED", 350_000, Duration.ofDays(3));
    }

    private <T> T tx(java.util.function.Supplier<T> work) {
        return db.tx.execute(status -> work.get());
    }

    private Quote quote(int seats) {
        return tx(() -> inventory.quote(trip.departureId(), seatCodes(seats))).orElseThrow();
    }

    private static List<String> seatCodes(int n) {
        List<String> codes = new ArrayList<>();
        for (int i = 1; i <= n; i++) codes.add(String.format("A%02d", i));
        return codes;
    }

    private HoldResult hold(List<String> seats) {
        Quote quote = tx(() -> inventory.quote(trip.departureId(), seats)).orElseThrow();
        return tx(() -> inventory.hold(new HoldCommand(UUID.randomUUID(), UUID.randomUUID(), trip.departureId(), seats, quote)));
    }

    private int activeAllocations() {
        return db.jdbc.queryForObject("SELECT count(*) FROM seat_allocations WHERE departure_id = ? AND state IN ('HELD','SOLD')",
                Integer.class, trip.departureId());
    }

    @Test
    void holdsFreeSeatsUnderOneReference() {
        HoldResult result = hold(List.of("A01", "A02"));
        assertThat(result.outcome()).isEqualTo(HoldOutcome.HELD);
        assertThat(result.expiresAt()).isEqualTo(db.clock.instant().plus(Duration.ofMinutes(10)));
        assertThat(result.currentQuote().totalPrice()).isEqualTo(700_000);
        assertThat(activeAllocations()).isEqualTo(2);
    }

    @Test
    void holdIsAllOrNothingWhenOneSeatIsTaken() {
        assertThat(hold(List.of("A02")).outcome()).isEqualTo(HoldOutcome.HELD);
        HoldResult second = hold(List.of("A01", "A02"));
        assertThat(second.outcome()).isEqualTo(HoldOutcome.CONFLICT);
        assertThat(activeAllocations()).isEqualTo(1);
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM seat_holds", Integer.class)).isEqualTo(1);
    }

    @Test
    void departureOnUnapprovedRouteIsNotSellable() {
        Fixture draft = db.departure("DRAFT", 350_000, Duration.ofDays(3));
        assertThat(tx(() -> inventory.quote(draft.departureId(), List.of("A01")))).isEmpty();
        Quote fake = new Quote(350_000, 350_000, "VND", "BUS_STANDARD", 1, db.clock.instant().plusSeconds(60));
        var result = tx(() -> inventory.hold(new HoldCommand(UUID.randomUUID(), UUID.randomUUID(), draft.departureId(), List.of("A01"), fake)));
        assertThat(result.outcome()).isEqualTo(HoldOutcome.NOT_SELLABLE);
    }

    @Test
    void staleOrChangedQuoteIsRejected() {
        Quote quote = quote(1);
        db.jdbc.update("UPDATE departures SET seat_price = 400000 WHERE id = ?", trip.departureId());
        var changed = tx(() -> inventory.hold(new HoldCommand(UUID.randomUUID(), UUID.randomUUID(), trip.departureId(), List.of("A01"), quote)));
        assertThat(changed.outcome()).isEqualTo(HoldOutcome.PRICE_CHANGED);
        assertThat(changed.currentQuote().unitPrice()).isEqualTo(400_000);
        assertThat(activeAllocations()).isZero();
    }

    @Test
    void unknownOrDuplicateSeatsAreInvalid() {
        Quote quote = quote(1);
        assertThatThrownBy(() -> tx(() -> inventory.hold(new HoldCommand(UUID.randomUUID(), UUID.randomUUID(), trip.departureId(), List.of("Z99"), quote))))
                .isInstanceOf(SeatInventoryService.InvalidCommand.class);
        assertThatThrownBy(() -> tx(() -> inventory.hold(new HoldCommand(UUID.randomUUID(), UUID.randomUUID(), trip.departureId(), List.of("A01", "A01"), quote))))
                .isInstanceOf(SeatInventoryService.InvalidCommand.class);
    }

    @Test
    void concurrentHoldsOnTheSameSeatProduceExactlyOneWinner() throws Exception {
        Quote quote = quote(1);
        int contenders = 8;
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(contenders);
        try {
            List<Future<HoldOutcome>> results = new ArrayList<>();
            for (int i = 0; i < contenders; i++) {
                Callable<HoldOutcome> attempt = () -> {
                    start.await();
                    return tx(() -> inventory.hold(new HoldCommand(UUID.randomUUID(), UUID.randomUUID(),
                            trip.departureId(), List.of("A03"), quote))).outcome();
                };
                results.add(pool.submit(attempt));
            }
            start.countDown();
            List<HoldOutcome> outcomes = new ArrayList<>();
            for (var result : results) outcomes.add(result.get());
            assertThat(outcomes).filteredOn(o -> o == HoldOutcome.HELD).hasSize(1);
            assertThat(outcomes).filteredOn(o -> o == HoldOutcome.CONFLICT).hasSize(contenders - 1);
            assertThat(activeAllocations()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void expiredHoldNoLongerBlocksTheSeatAndCannotBeConfirmedOnceTaken() {
        HoldResult first = hold(List.of("A05"));
        db.clock.advance(Duration.ofMinutes(11));
        HoldResult second = hold(List.of("A05"));
        assertThat(second.outcome()).isEqualTo(HoldOutcome.HELD);
        assertThat(tx(() -> inventory.confirm(first.holdRef()))).isEqualTo(ConfirmOutcome.HOLD_EXPIRED);
        assertThat(tx(() -> inventory.confirm(second.holdRef()))).isEqualTo(ConfirmOutcome.CONFIRMED);
        assertThat(activeAllocations()).isEqualTo(1);
    }

    @Test
    void lateConfirmRetakesSeatsThatAreStillFree() {
        HoldResult held = hold(List.of("A06", "A07"));
        db.clock.advance(Duration.ofMinutes(30));
        assertThat(tx(() -> inventory.sweepExpired(100))).isEqualTo(1);
        assertThat(activeAllocations()).isZero();
        assertThat(tx(() -> inventory.confirm(held.holdRef()))).isEqualTo(ConfirmOutcome.CONFIRMED);
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM seat_allocations WHERE state = 'SOLD'", Integer.class)).isEqualTo(2);
    }

    @Test
    void confirmIsStableAndReleaseIsIdempotent() {
        HoldResult held = hold(List.of("A08"));
        assertThat(tx(() -> inventory.confirm(held.holdRef()))).isEqualTo(ConfirmOutcome.CONFIRMED);
        assertThat(tx(() -> inventory.confirm(held.holdRef()))).isEqualTo(ConfirmOutcome.CONFIRMED);

        HoldResult other = hold(List.of("A09"));
        db.tx.executeWithoutResult(s -> inventory.release(other.holdRef()));
        db.tx.executeWithoutResult(s -> inventory.release(other.holdRef()));
        db.tx.executeWithoutResult(s -> inventory.release(UUID.randomUUID()));
        assertThat(activeAllocations()).isEqualTo(1);
        assertThat(tx(() -> inventory.confirm(other.holdRef()))).isEqualTo(ConfirmOutcome.CONFLICT);
        assertThat(tx(() -> inventory.release(held.holdRef()))).isEqualTo(SeatInventoryService.ReleaseOutcome.ALREADY_CONFIRMED);
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM seat_allocations WHERE hold_id = ? AND state = 'SOLD'",
                Integer.class, held.holdRef())).isEqualTo(1);
    }

    @Test
    void confirmSucceedsAfterTheRouteIsHiddenOrUnapproved() {
        HoldResult held = hold(List.of("A10"));
        db.jdbc.update("UPDATE routes SET active = false, status = 'PENDING_APPROVAL' WHERE id = (SELECT route_id FROM departures WHERE id = ?)",
                trip.departureId());
        assertThat(tx(() -> inventory.confirm(held.holdRef()))).isEqualTo(ConfirmOutcome.CONFIRMED);
    }

    @Test
    void confirmFailsOnceTheDepartureHasLeft() {
        HoldResult held = hold(List.of("A11"));
        db.clock.advance(Duration.ofDays(4));
        assertThat(tx(() -> inventory.confirm(held.holdRef()))).isEqualTo(ConfirmOutcome.CONFLICT);
        assertThat(activeAllocations()).isZero();
    }

    @Test
    void salesStopThirtyMinutesBeforeDeparture() {
        Quote early = quote(1);
        db.clock.advance(Duration.ofDays(3).minusMinutes(31));
        assertThat(tx(() -> inventory.quote(trip.departureId(), seatCodes(1)))).isPresent();
        HoldResult lastMinute = hold(List.of("A14"));
        assertThat(lastMinute.outcome()).isEqualTo(HoldOutcome.HELD);

        db.clock.advance(Duration.ofMinutes(1));
        assertThat(tx(() -> inventory.quote(trip.departureId(), seatCodes(1)))).isEmpty();
        assertThat(tx(() -> inventory.hold(new HoldCommand(UUID.randomUUID(), UUID.randomUUID(), trip.departureId(), seatCodes(1), early)))
                .outcome()).isEqualTo(HoldOutcome.NOT_SELLABLE);
        assertThat(tx(() -> inventory.confirm(lastMinute.holdRef()))).isEqualTo(ConfirmOutcome.CONFIRMED);
    }

    @Test
    void guestCancellationFollowsTheCapturedPolicy() {
        HoldResult held = hold(List.of("A10", "A11"));
        tx(() -> inventory.confirm(held.holdRef()));
        var early = tx(() -> inventory.cancel(held.holdRef(), Initiator.GUEST));
        assertThat(early.outcome()).isEqualTo(CancelOutcome.CANCELLED);
        assertThat(early.refundable()).isEqualTo(700_000);
        assertThat(activeAllocations()).isZero();

        HoldResult late = hold(List.of("A12"));
        tx(() -> inventory.confirm(late.holdRef()));
        db.clock.advance(Duration.ofDays(3).minusHours(2));
        assertThat(tx(() -> inventory.cancel(late.holdRef(), Initiator.GUEST)).refundable()).isZero();
    }

    @Test
    void compensationAlwaysRefundsInFullAndUnconfirmedLegsAreNotCancellable() {
        HoldResult held = hold(List.of("A13"));
        assertThat(tx(() -> inventory.cancel(held.holdRef(), Initiator.COMPENSATION)).outcome()).isEqualTo(CancelOutcome.NOT_CANCELLABLE);
        tx(() -> inventory.confirm(held.holdRef()));
        db.clock.advance(Duration.ofDays(3).minusHours(1));
        var result = tx(() -> inventory.cancel(held.holdRef(), Initiator.COMPENSATION));
        assertThat(result.refundable()).isEqualTo(350_000);
        assertThat(tx(() -> inventory.cancel(held.holdRef(), Initiator.GUEST)).refundable()).isEqualTo(350_000);
    }

    @Test
    void operatorCancellationReleasesHoldsAndEmitsOneEventPerConfirmedLeg() throws Exception {
        HoldResult a = hold(List.of("A14")), b = hold(List.of("A15")), open = hold(List.of("A16"));
        tx(() -> inventory.confirm(a.holdRef()));
        tx(() -> inventory.confirm(b.holdRef()));
        Actor owner = new Actor(trip.operatorId(), Actor.OPERATOR_ROLE);
        db.tx.executeWithoutResult(s -> inventory.cancelDeparture(owner, trip.departureId(), "Xe hỏng"));
        db.tx.executeWithoutResult(s -> inventory.cancelDeparture(owner, trip.departureId(), "Xe hỏng"));

        assertThat(activeAllocations()).isZero();
        assertThat(db.jdbc.queryForObject("SELECT status FROM seat_holds WHERE id = ?", String.class, open.holdRef())).isEqualTo("RELEASED");
        var events = db.jdbc.queryForList("SELECT payload::text FROM event_outbox WHERE routing_key = 'leg.cancelled_by_provider'", String.class);
        assertThat(events).hasSize(2);
        var first = db.json.readTree(events.getFirst());
        assertThat(first.get("refundEntitlement").asText()).isEqualTo("FULL");
        assertThat(first.get("provider").asText()).isEqualTo("TRANSPORT");
        assertThat(tx(() -> inventory.cancel(a.holdRef(), Initiator.GUEST)).refundable()).isEqualTo(350_000);
        assertThat(tx(() -> inventory.quote(trip.departureId(), List.of("A20")))).isEmpty();
    }

    @Test
    void anotherOperatorCannotCancelTheDeparture() {
        Actor stranger = new Actor(UUID.randomUUID(), Actor.OPERATOR_ROLE);
        assertThatThrownBy(() -> db.tx.executeWithoutResult(s -> inventory.cancelDeparture(stranger, trip.departureId(), "x")))
                .isInstanceOf(com.example.transportservice.web.ApiException.class);
        assertThat(db.jdbc.queryForObject("SELECT status FROM departures WHERE id = ?", String.class, trip.departureId())).isEqualTo("SCHEDULED");
    }
}
