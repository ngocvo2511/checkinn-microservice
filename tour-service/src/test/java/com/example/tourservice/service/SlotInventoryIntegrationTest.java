package com.example.tourservice.service;

import com.example.tourservice.security.Actor;
import com.example.tourservice.service.SlotInventoryService.CancelOutcome;
import com.example.tourservice.service.SlotInventoryService.ConfirmOutcome;
import com.example.tourservice.service.SlotInventoryService.HoldCommand;
import com.example.tourservice.service.SlotInventoryService.HoldOutcome;
import com.example.tourservice.service.SlotInventoryService.HoldResult;
import com.example.tourservice.service.SlotInventoryService.Initiator;
import com.example.tourservice.service.SlotInventoryService.Quote;
import com.example.tourservice.support.TourDatabase;
import com.example.tourservice.support.TourDatabase.Fixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers(disabledWithoutDocker = true)
class SlotInventoryIntegrationTest {

    private TourDatabase db;
    private SlotInventoryService inventory;
    private Fixture tour;

    @BeforeEach
    void setUp() {
        db = new TourDatabase();
        inventory = db.inventory();
        tour = db.departure("APPROVED", "TOUR_FLEX", 1_200_000, 5, 3, 20, 10);
    }

    private HoldResult hold(Fixture target, int slots) {
        Quote quote = db.inTx(() -> inventory.quote(target.departureId(), slots)).orElseThrow();
        return db.inTx(() -> inventory.hold(new HoldCommand(UUID.randomUUID(), UUID.randomUUID(), target.departureId(), slots, quote)));
    }

    private HoldResult hold(int slots) {
        return hold(tour, slots);
    }

    @Test
    void holdsWithinCapacityAndRejectsOverCapacityWithoutSideEffects() {
        assertThat(hold(3).outcome()).isEqualTo(HoldOutcome.HELD);
        assertThat(db.counters(tour.departureId())).containsExactly(3, 0);
        assertThat(hold(3).outcome()).isEqualTo(HoldOutcome.CONFLICT);
        assertThat(db.counters(tour.departureId())).containsExactly(3, 0);
        assertThat(hold(2).outcome()).isEqualTo(HoldOutcome.HELD);
    }

    @Test
    void concurrentHoldsForTheLastSlotsNeverOverbook() throws Exception {
        Quote quote = db.inTx(() -> inventory.quote(tour.departureId(), 2)).orElseThrow();
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(6);
        try {
            List<Future<HoldOutcome>> results = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return db.inTx(() -> inventory.hold(new HoldCommand(UUID.randomUUID(), UUID.randomUUID(), tour.departureId(), 2, quote))).outcome();
                }));
            }
            start.countDown();
            List<HoldOutcome> outcomes = new ArrayList<>();
            for (var result : results) outcomes.add(result.get());
            assertThat(outcomes).filteredOn(o -> o == HoldOutcome.HELD).hasSize(2);
            assertThat(db.counters(tour.departureId())[0]).isEqualTo(4);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void holdsAreRejectedAfterTheCutoffDayAndOnUnapprovedTours() {
        Fixture draft = db.departure("DRAFT", "TOUR_FLEX", 900_000, 10, 1, 20, 10);
        assertThat(db.inTx(() -> inventory.quote(draft.departureId(), 1))).isEmpty();
        db.clock.advance(Duration.ofDays(10));
        assertThat(db.inTx(() -> inventory.quote(tour.departureId(), 1))).isPresent();
        db.clock.advance(Duration.ofDays(1));
        assertThat(db.inTx(() -> inventory.quote(tour.departureId(), 1))).isEmpty();
    }

    @Test
    void expiredHoldsReturnTheirSlotsAndLateConfirmRetakesOnlyIfStillFree() {
        HoldResult first = hold(4);
        db.clock.advance(Duration.ofMinutes(13));
        HoldResult second = hold(3);
        assertThat(second.outcome()).isEqualTo(HoldOutcome.HELD);
        assertThat(db.counters(tour.departureId())).containsExactly(3, 0);
        assertThat(db.inTx(() -> inventory.confirm(first.holdRef()))).isEqualTo(ConfirmOutcome.HOLD_EXPIRED);

        HoldResult small = hold(2);
        db.clock.advance(Duration.ofMinutes(13));
        assertThat(db.inTx(() -> inventory.sweepExpired(10))).isEqualTo(5);
        assertThat(db.counters(tour.departureId())).containsExactly(0, 0);
        assertThat(db.inTx(() -> inventory.confirm(small.holdRef()))).isEqualTo(ConfirmOutcome.CONFIRMED);
        assertThat(db.counters(tour.departureId())).containsExactly(0, 2);
    }

    @Test
    void confirmReleaseAndGuestCancellationKeepCountersConsistent() {
        HoldResult held = hold(2);
        assertThat(db.inTx(() -> inventory.confirm(held.holdRef()))).isEqualTo(ConfirmOutcome.CONFIRMED);
        assertThat(db.inTx(() -> inventory.confirm(held.holdRef()))).isEqualTo(ConfirmOutcome.CONFIRMED);
        assertThat(db.counters(tour.departureId())).containsExactly(0, 2);

        HoldResult released = hold(1);
        db.tx.executeWithoutResult(s -> inventory.release(released.holdRef()));
        db.tx.executeWithoutResult(s -> inventory.release(released.holdRef()));
        assertThat(db.counters(tour.departureId())).containsExactly(0, 2);
        assertThat(db.inTx(() -> inventory.release(held.holdRef()))).isEqualTo(SlotInventoryService.ReleaseOutcome.ALREADY_CONFIRMED);
        assertThat(db.counters(tour.departureId())).containsExactly(0, 2);

        db.clock.advance(Duration.ofDays(12));
        var cancelled = db.inTx(() -> inventory.cancel(held.holdRef(), Initiator.GUEST));
        assertThat(cancelled.outcome()).isEqualTo(CancelOutcome.CANCELLED);
        assertThat(cancelled.refundable()).isEqualTo(2_400_000);
        assertThat(db.counters(tour.departureId())).containsExactly(0, 0);
    }

    @Test
    void confirmSucceedsAfterTheTourIsHiddenOrUnapproved() {
        HoldResult held = hold(2);
        db.jdbc.update("UPDATE tours SET active = false, status = 'PENDING_APPROVAL' WHERE id = (SELECT tour_id FROM tour_departures WHERE id = ?)",
                tour.departureId());
        assertThat(db.inTx(() -> inventory.confirm(held.holdRef()))).isEqualTo(ConfirmOutcome.CONFIRMED);
        assertThat(db.counters(tour.departureId())).containsExactly(0, 2);
    }

    @Test
    void guestRefundShrinksInsideThePolicyWindowButCompensationIsAlwaysFull() {
        HoldResult a = hold(1), b = hold(1);
        db.inTx(() -> inventory.confirm(a.holdRef()));
        db.inTx(() -> inventory.confirm(b.holdRef()));
        db.clock.advance(Duration.ofDays(19));
        assertThat(db.inTx(() -> inventory.cancel(a.holdRef(), Initiator.GUEST)).refundable()).isZero();
        assertThat(db.inTx(() -> inventory.cancel(b.holdRef(), Initiator.COMPENSATION)).refundable()).isEqualTo(1_200_000);
    }

    @Test
    void cutoffGuaranteesWhenMinimumIsMetAndCancelsWithRefundsOtherwise() throws Exception {
        Fixture full = db.departure("APPROVED", "TOUR_FLEX", 1_000_000, 10, 2, 20, 10);
        HoldResult x = hold(full, 2);
        db.inTx(() -> inventory.confirm(x.holdRef()));
        HoldResult a = hold(1), b = hold(1), open = hold(1);
        db.inTx(() -> inventory.confirm(a.holdRef()));
        db.inTx(() -> inventory.confirm(b.holdRef()));

        db.clock.advance(Duration.ofDays(11));
        var first = db.inTx(() -> inventory.finalizeDue(100));
        assertThat(first.guaranteed()).isEqualTo(1);
        assertThat(first.cancelled()).isEqualTo(1);
        var again = db.inTx(() -> inventory.finalizeDue(100));
        assertThat(again.guaranteed() + again.cancelled()).isZero();

        assertThat(db.jdbc.queryForObject("SELECT status FROM tour_departures WHERE id = ?", String.class, full.departureId())).isEqualTo("GUARANTEED");
        assertThat(db.jdbc.queryForObject("SELECT status FROM tour_departures WHERE id = ?", String.class, tour.departureId())).isEqualTo("CANCELLED");
        assertThat(db.jdbc.queryForObject("SELECT status FROM tour_holds WHERE id = ?", String.class, open.holdRef())).isEqualTo("RELEASED");
        var events = db.jdbc.queryForList("SELECT payload::text FROM event_outbox", String.class);
        assertThat(events).hasSize(2);
        var event = db.json.readTree(events.getFirst());
        assertThat(event.get("reasonCode").asText()).isEqualTo("MIN_GROUP_NOT_MET");
        assertThat(event.get("provider").asText()).isEqualTo("TOUR");
        assertThat(db.inTx(() -> inventory.cancel(a.holdRef(), Initiator.GUEST)).refundable()).isEqualTo(1_200_000);
    }

    @Test
    void cutoffWaitsForALiveHoldWhoseConfirmationCanMeetTheMinimum() {
        HoldResult a = hold(1), b = hold(1), late = hold(1);
        db.inTx(() -> inventory.confirm(a.holdRef()));
        db.inTx(() -> inventory.confirm(b.holdRef()));
        db.clock.advance(Duration.ofDays(11));
        // Stands for a hold placed just before midnight on the cutoff day, still unexpired after it.
        db.jdbc.update("UPDATE tour_holds SET expires_at = ? WHERE id = ?",
                java.sql.Timestamp.from(db.clock.instant().plus(Duration.ofMinutes(10))), late.holdRef());

        var deferred = db.inTx(() -> inventory.finalizeDue(100));
        assertThat(deferred.guaranteed() + deferred.cancelled()).isZero();
        assertThat(db.inTx(() -> inventory.confirm(late.holdRef()))).isEqualTo(ConfirmOutcome.CONFIRMED);

        var decided = db.inTx(() -> inventory.finalizeDue(100));
        assertThat(decided.guaranteed()).isEqualTo(1);
        assertThat(db.jdbc.queryForObject("SELECT status FROM tour_departures WHERE id = ?", String.class, tour.departureId())).isEqualTo("GUARANTEED");
    }

    @Test
    void operatorCancelsAGuaranteedDepartureAndOnlyTheOwnerMay() {
        HoldResult a = hold(3);
        db.inTx(() -> inventory.confirm(a.holdRef()));
        db.clock.advance(Duration.ofDays(11));
        db.inTx(() -> inventory.finalizeDue(100));

        Actor stranger = new Actor(UUID.randomUUID(), Actor.OPERATOR_ROLE);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> db.tx.executeWithoutResult(s -> inventory.cancelDeparture(stranger, tour.departureId(), "x")))
                .isInstanceOf(com.example.tourservice.web.ApiException.class);
        Actor owner = new Actor(tour.operatorId(), Actor.OPERATOR_ROLE);
        db.tx.executeWithoutResult(s -> inventory.cancelDeparture(owner, tour.departureId(), "Thời tiết xấu"));
        db.tx.executeWithoutResult(s -> inventory.cancelDeparture(owner, tour.departureId(), "Thời tiết xấu"));
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM event_outbox", Integer.class)).isEqualTo(1);
        assertThat(db.counters(tour.departureId())).containsExactly(0, 0);
    }
}
