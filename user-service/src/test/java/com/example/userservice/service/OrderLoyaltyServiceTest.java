package com.example.userservice.service;

import static com.example.userservice.contract.TestIds.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.example.userservice.dto.ApplyPointsRequest;
import com.example.userservice.dto.ReservePointsRequest;
import com.example.userservice.dto.order.*;
import com.example.userservice.exception.OrderLoyaltyException;
import com.example.userservice.model.*;
import com.example.userservice.regulations.RegulationClient;
import com.example.userservice.repository.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class OrderLoyaltyServiceTest {
    final UUID user = UUID.randomUUID();
    final UUID order = id("order-1");
    final UUID reservation = id("order-1-points-1");
    final LoyaltyPointsRepository accounts = mock(LoyaltyPointsRepository.class);
    final PointsTransactionRepository ledgerRows = mock(PointsTransactionRepository.class);
    final LoyaltyCommandRepository commands = mock(LoyaltyCommandRepository.class);
    final PointsReservationRepository reservations = mock(PointsReservationRepository.class);
    final RegulationClient rates = mock(RegulationClient.class);
    final LoyaltyCommandLock lock = mock(LoyaltyCommandLock.class);
    final List<PointsTransaction> rows = new ArrayList<>();
    final Map<String, LoyaltyCommand> receipts = new LinkedHashMap<>();
    final Map<UUID, PointsReservation> holds = new LinkedHashMap<>();
    final LoyaltyPoints account = LoyaltyPoints.builder().id(UUID.randomUUID()).userId(user)
            .totalPoints(1000L).usedPoints(0L).availablePoints(1000L).build();
    final SimpleMeterRegistry metrics = new SimpleMeterRegistry();
    final OrderLoyaltyLedger ledger = new OrderLoyaltyLedger(accounts, ledgerRows, commands, reservations, lock);
    final OrderLoyaltyService orders = new OrderLoyaltyService(ledger, rates, metrics);
    final LoyaltyPointsService bookings = new LoyaltyPointsService(accounts, ledgerRows, rates, commands, lock, reservations);

    @BeforeEach void setup() {
        when(accounts.findAllByUserId(user)).thenReturn(List.of(account));
        when(accounts.save(any())).thenAnswer(call -> call.getArgument(0));
        when(ledgerRows.findByBookingId(any())).thenAnswer(call -> rows.stream()
                .filter(row -> Objects.equals(row.getBookingId(), call.getArgument(0))).toList());
        when(ledgerRows.save(any())).thenAnswer(call -> { PointsTransaction row = call.getArgument(0); rows.add(row); return row; });
        when(commands.existsById(any())).thenAnswer(call -> receipts.containsKey(call.<String>getArgument(0)));
        when(commands.findById(any())).thenAnswer(call -> Optional.ofNullable(receipts.get(call.<String>getArgument(0))));
        when(commands.findByBookingIdAndCommandType(any(), any())).thenAnswer(call -> receipts.values().stream()
                .filter(c -> c.getBookingId().equals(call.getArgument(0)) && c.getCommandType().equals(call.getArgument(1))).findFirst());
        when(commands.existsByBookingIdAndCommandTypeIn(any(), any())).thenAnswer(call -> receipts.values().stream()
                .anyMatch(c -> c.getBookingId().equals(call.getArgument(0)) && call.<Collection<String>>getArgument(1).contains(c.getCommandType())));
        when(commands.save(any())).thenAnswer(call -> { LoyaltyCommand c = call.getArgument(0); receipts.put(c.getCommandKey(), c); return c; });
        when(reservations.findById(any())).thenAnswer(call -> Optional.ofNullable(holds.get(call.<UUID>getArgument(0))));
        when(reservations.existsById(any())).thenAnswer(call -> holds.containsKey(call.<UUID>getArgument(0)));
        when(reservations.save(any())).thenAnswer(call -> { PointsReservation h = call.getArgument(0); holds.put(h.getBookingId(), h); return h; });
        when(reservations.saveAndFlush(any())).thenAnswer(call -> { PointsReservation h = call.getArgument(0); holds.put(h.getBookingId(), h); return h; });
        when(reservations.existsByOrderIdAndState(any(), any())).thenAnswer(call -> holds.values().stream()
                .anyMatch(h -> call.getArgument(0).equals(h.getOrderId()) && h.getState() == call.getArgument(1)));
        when(reservations.sumHeldByUserId(any())).thenAnswer(call -> holds.values().stream()
                .filter(h -> h.getUserId().equals(call.getArgument(0)) && h.getState() == PointsReservationState.HELD)
                .mapToLong(PointsReservation::getPoints).sum());
        when(rates.getRedemptionConversionRate()).thenReturn(new BigDecimal("100"));
        when(rates.getEarnConversionRate()).thenReturn(new BigDecimal("1000"));
    }

    // ---- reserve / get

    @Test void reserveHoldsPointsAgainstTheOneBalance() {
        var held = orders.reserve(reserveRequest(id("cmd-reserve"), reservation, 500));
        assertThat(held).isEqualTo(new OrderPointsReservationResponse(reservation, order, user, 500, 50_000,
                new BigDecimal("100"), held.holdExpiresAt(), "HELD", 0));
        assertThat(bookings.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(500L);
        assertThat(account.getUsedPoints()).isZero();
        assertThat(rows).isEmpty();
        var receipt = receipts.get("order:" + id("cmd-reserve"));
        assertThat(receipt.getBookingId()).isEqualTo(reservation);
        assertThat(receipt.getCommandType()).isEqualTo("ORDER_RESERVE");
        assertThat(receipt.getParentRef()).isEqualTo(order.toString());
        assertThat(holds.get(reservation).getCorrelationType()).isEqualTo(ReservationCorrelation.ORDER);
        assertThat(orders.get(reservation)).isEqualTo(held);
        assertThat(count("ORDER_RESERVE", "applied")).isEqualTo(1);
    }

    @Test void reserveAppliesTheBookingCapOfHalfTheOrderAmount() {
        var held = orders.reserve(new OrderPointsReserveRequest(id("cmd"), user, order, reservation, 900L, 100_000L, later()));
        assertThat(held.points()).isEqualTo(500L);
        assertThat(held.discountAmount()).isEqualTo(50_000L);
    }

    @Test void reserveReplayReturnsTheStoredResultWithoutReadingRates() {
        var request = reserveRequest(id("cmd-reserve"), reservation, 500);
        var first = orders.reserve(request);
        when(rates.getRedemptionConversionRate()).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
        assertThat(orders.reserve(request)).isEqualTo(first);
        assertThat(holds).hasSize(1);
        assertThat(receipts).hasSize(1);
        assertThat(count("ORDER_RESERVE", "replayed")).isEqualTo(1);
    }

    @Test void sameCommandWithDifferentInputIsAnIdempotencyConflict() {
        var deadline = later();
        orders.reserve(new OrderPointsReserveRequest(id("cmd"), user, order, reservation, 500L, 1_000_000L, deadline));
        rejected(IDEMPOTENCY(), () -> orders.reserve(new OrderPointsReserveRequest(id("cmd"), user, order, reservation, 400L, 1_000_000L, deadline)));
        rejected(IDEMPOTENCY(), () -> orders.reserve(new OrderPointsReserveRequest(id("cmd"), user, order, reservation, 500L, 1_000_000L, deadline.plusSeconds(1))));
        rejected(IDEMPOTENCY(), () -> orders.reserve(new OrderPointsReserveRequest(id("cmd"), user, id("other-order"), reservation, 500L, 1_000_000L, deadline)));
        assertThat(count("ORDER_RESERVE", "idempotency_conflict")).isEqualTo(3);
    }

    @Test void secondCommandForTheSameReservationIsAnIdempotencyConflict() {
        var deadline = later();
        orders.reserve(new OrderPointsReserveRequest(id("cmd-a"), user, order, reservation, 500L, 1_000_000L, deadline));
        rejected(IDEMPOTENCY(), () -> orders.reserve(new OrderPointsReserveRequest(id("cmd-b"), user, order, reservation, 500L, 1_000_000L, deadline)));
        assertThat(holds).hasSize(1);
    }

    @Test void reserveCannotReuseABookingReservationKey() {
        holds.put(reservation, PointsReservation.builder().bookingId(reservation).userId(user).points(10L).state(PointsReservationState.HELD).build());
        rejected(IDEMPOTENCY(), () -> orders.reserve(reserveRequest(id("cmd"), reservation, 100)));
        rejected(OrderLoyaltyErrorCode.RESERVATION_NOT_FOUND, () -> orders.get(reservation));
    }

    @Test void insufficientPointsAreRejectedAndTheBalanceIsUnchanged() {
        rejected(OrderLoyaltyErrorCode.INSUFFICIENT_POINTS,
                () -> orders.reserve(new OrderPointsReserveRequest(id("cmd"), user, order, reservation, 1500L, 10_000_000L, later())));
        assertThat(holds).isEmpty();
        assertThat(receipts).isEmpty();
        assertThat(bookings.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(1000L);
        verify(accounts, never()).save(any());
    }

    @Test void anOrderHasAtMostOneHeldReservation() {
        orders.reserve(reserveRequest(id("cmd-1"), reservation, 100));
        rejected(OrderLoyaltyErrorCode.ORDER_HAS_HELD_RESERVATION, () -> orders.reserve(reserveRequest(id("cmd-2"), id("order-1-points-2"), 100)));
        orders.release(reservation, new OrderPointsReleaseRequest(id("cmd-rel"), user, order));
        assertThat(orders.reserve(reserveRequest(id("cmd-3"), id("order-1-points-3"), 100)).state()).isEqualTo("HELD");
    }

    @Test void concurrentReserveBlockedByTheUniqueIndexIsMapped() {
        doThrow(integrityViolation("points_reservations_order_held")).when(reservations).saveAndFlush(any());
        rejected(OrderLoyaltyErrorCode.ORDER_HAS_HELD_RESERVATION, () -> orders.reserve(reserveRequest(id("cmd"), reservation, 100)));
        assertThat(receipts).isEmpty();
    }

    @Test void otherIntegrityViolationsOnReserveAreNotMapped() {
        var other = integrityViolation("points_reservations_returned");
        doThrow(other).when(reservations).saveAndFlush(any());
        assertThatThrownBy(() -> orders.reserve(reserveRequest(id("cmd"), reservation, 100))).isSameAs(other);
        assertThat(receipts).isEmpty();
        assertThat(count("ORDER_RESERVE", "dependency_unavailable")).isEqualTo(1);
    }

    @Test void reserveCannotReuseAnIdWithBookingReceipts() {
        for (String type : List.of("EARN", "USE", "CANCEL")) {
            UUID collision = id("collision-" + type);
            receipts.put(collision + "|" + type, LoyaltyCommand.builder().commandKey(collision + "|" + type).bookingId(collision)
                    .commandType(type).userId(user).resultPoints(0L).build());
            rejected(IDEMPOTENCY(), () -> orders.reserve(reserveRequest(id("cmd-" + type), collision, 100)));
        }
        assertThat(holds).isEmpty();
    }

    @Test void anOrderPaidWithPointsCannotReserveAgain() {
        committed(500);
        rejected(OrderLoyaltyErrorCode.ORDER_POINTS_ALREADY_COMMITTED, () -> orders.reserve(reserveRequest(id("cmd-again"), id("order-1-points-2"), 100)));
        assertThat(holds).hasSize(1);
    }

    @Test void reserveAfterTheDeadlineIsRejected() {
        rejected(OrderLoyaltyErrorCode.HOLD_DEADLINE_PASSED, () -> orders.reserve(
                new OrderPointsReserveRequest(id("cmd"), user, order, reservation, 100L, 1_000_000L, Instant.now().minusSeconds(1))));
        assertThat(holds).isEmpty();
    }

    @Test void reserveWithoutARateFailsClosed() {
        when(rates.getRedemptionConversionRate()).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
        rejected(OrderLoyaltyErrorCode.DEPENDENCY_UNAVAILABLE, () -> orders.reserve(reserveRequest(id("cmd"), reservation, 100)));
        verifyNoInteractions(lock);
        assertThat(holds).isEmpty();
    }

    @Test void ambiguousAccountsRequireReconciliation() {
        when(ledgerRows.hasAmbiguousEarningOrUse(user)).thenReturn(true);
        rejected(OrderLoyaltyErrorCode.ACCOUNT_RECONCILIATION_REQUIRED, () -> orders.reserve(reserveRequest(id("cmd"), reservation, 100)));
        rejected(OrderLoyaltyErrorCode.ACCOUNT_RECONCILIATION_REQUIRED, () -> orders.earn(id("leg"), earnRequest(id("cmd-earn"), 10_000)));
    }

    @Test void invalidRequestsAreRejectedBeforeAnyLock() {
        rejected(OrderLoyaltyErrorCode.INVALID_REQUEST, () -> orders.reserve(new OrderPointsReserveRequest(id("cmd"), user, order, reservation, 0L, 1_000L, later())));
        rejected(OrderLoyaltyErrorCode.INVALID_REQUEST, () -> orders.reserve(new OrderPointsReserveRequest(id("cmd"), null, order, reservation, 1L, 1_000L, later())));
        rejected(OrderLoyaltyErrorCode.INVALID_REQUEST, () -> orders.commit(reservation, new OrderPointsCommitRequest(id("cmd"), user, order, 1L, -1L)));
        rejected(OrderLoyaltyErrorCode.INVALID_REQUEST, () -> orders.returnPoints(reservation, new OrderPointsReturnRequest(id("cmd"), user, order, null, id("refund"), 1L, 0L)));
        rejected(OrderLoyaltyErrorCode.INVALID_REQUEST, () -> orders.earn(id("leg"), new OrderPointsEarnRequest(id("cmd"), user, order, -1L)));
        verifyNoInteractions(lock);
    }

    // ---- commit / release

    @Test void commitUsesTheHeldPointsOnceAndRecordsOrderUse() {
        orders.reserve(reserveRequest(id("cmd-reserve"), reservation, 500));
        var commit = new OrderPointsCommitRequest(id("cmd-commit"), user, order, 500L, 50_000L);
        assertThat(orders.commit(reservation, commit).state()).isEqualTo("COMMITTED");
        assertThat(orders.commit(reservation, commit).state()).isEqualTo("COMMITTED");
        assertThat(account.getUsedPoints()).isEqualTo(500L);
        assertThat(bookings.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(500L);
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.getBookingId()).isEqualTo(order);
            assertThat(row.getTransactionType()).isEqualTo("ORDER_USE");
            assertThat(row.getPoints()).isEqualTo(500L);
        });
        rejected(IDEMPOTENCY(), () -> orders.commit(reservation, new OrderPointsCommitRequest(id("cmd-commit-2"), user, order, 500L, 50_000L)));
        assertThat(count("ORDER_COMMIT", "applied")).isEqualTo(1);
        assertThat(count("ORDER_COMMIT", "replayed")).isEqualTo(1);
    }

    @Test void commitMustMatchTheReservation() {
        orders.reserve(reserveRequest(id("cmd-reserve"), reservation, 500));
        rejected(OrderLoyaltyErrorCode.RESERVATION_MISMATCH, () -> orders.commit(reservation, new OrderPointsCommitRequest(id("c1"), user, order, 499L, 50_000L)));
        rejected(OrderLoyaltyErrorCode.RESERVATION_MISMATCH, () -> orders.commit(reservation, new OrderPointsCommitRequest(id("c2"), user, order, 500L, 49_999L)));
        rejected(OrderLoyaltyErrorCode.RESERVATION_MISMATCH, () -> orders.commit(reservation, new OrderPointsCommitRequest(id("c3"), user, id("other-order"), 500L, 50_000L)));
        rejected(OrderLoyaltyErrorCode.RESERVATION_NOT_FOUND, () -> orders.commit(id("unknown"), new OrderPointsCommitRequest(id("c4"), user, order, 500L, 50_000L)));
        assertThat(account.getUsedPoints()).isZero();
    }

    @Test void commitIsAllowedAfterTheHoldDeadline() {
        orders.reserve(reserveRequest(id("cmd-reserve"), reservation, 500));
        holds.get(reservation).setHoldExpiresAt(Instant.now().minusSeconds(3600));
        assertThat(orders.commit(reservation, new OrderPointsCommitRequest(id("cmd-commit"), user, order, 500L, 50_000L)).state())
                .isEqualTo("COMMITTED");
    }

    @Test void releaseAfterCommitIsRejected() {
        orders.reserve(reserveRequest(id("cmd-reserve"), reservation, 500));
        orders.commit(reservation, new OrderPointsCommitRequest(id("cmd-commit"), user, order, 500L, 50_000L));
        rejected(OrderLoyaltyErrorCode.RESERVATION_COMMITTED, () -> orders.release(reservation, new OrderPointsReleaseRequest(id("cmd-release"), user, order)));
        assertThat(account.getUsedPoints()).isEqualTo(500L);
    }

    @Test void releaseRestoresSpendablePointsAndBlocksALaterCommit() {
        orders.reserve(reserveRequest(id("cmd-reserve"), reservation, 500));
        var release = new OrderPointsReleaseRequest(id("cmd-release"), user, order);
        assertThat(orders.release(reservation, release).state()).isEqualTo("CANCELLED");
        assertThat(orders.release(reservation, release).state()).isEqualTo("CANCELLED");
        assertThat(bookings.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(1000L);
        assertThat(rows).isEmpty();
        rejected(OrderLoyaltyErrorCode.RESERVATION_RELEASED, () -> orders.commit(reservation, new OrderPointsCommitRequest(id("cmd-commit"), user, order, 500L, 50_000L)));
        rejected(IDEMPOTENCY(), () -> orders.release(reservation, new OrderPointsReleaseRequest(id("cmd-release-2"), user, order)));
        rejected(IDEMPOTENCY(), () -> orders.release(reservation, new OrderPointsReleaseRequest(id("cmd-release"), user, id("other-order"))));
    }

    @Test void releaseAfterTheHoldDeadlineStillReleases() {
        orders.reserve(reserveRequest(id("cmd-reserve"), reservation, 500));
        holds.get(reservation).setHoldExpiresAt(Instant.now().minusSeconds(3600));
        assertThat(orders.release(reservation, new OrderPointsReleaseRequest(id("cmd-release"), user, order)).state()).isEqualTo("CANCELLED");
        assertThat(bookings.getLoyaltyPoints(user).getReservedPoints()).isZero();
    }

    @Test void releaseByAnotherUserIsAMismatch() {
        orders.reserve(reserveRequest(id("cmd-reserve"), reservation, 500));
        rejected(OrderLoyaltyErrorCode.RESERVATION_MISMATCH, () -> orders.release(reservation, new OrderPointsReleaseRequest(id("cmd"), UUID.randomUUID(), order)));
        assertThat(holds.get(reservation).getState()).isEqualTo(PointsReservationState.HELD);
    }

    // ---- returns

    @Test void returnsAreBoundedByTheRedeemedPoints() {
        committed(500);
        var first = new OrderPointsReturnRequest(id("cmd-ret-1"), user, order, id("leg-1"), id("refund-1"), 200L, 20_000L);
        assertThat(orders.returnPoints(reservation, first)).isEqualTo(new OrderPointsReturnResponse(id("cmd-ret-1"), reservation, id("refund-1"), 200, 200, 500));
        assertThat(orders.returnPoints(reservation, first).totalReturnedPoints()).isEqualTo(200L);
        assertThat(account.getUsedPoints()).isEqualTo(300L);
        rejected(OrderLoyaltyErrorCode.RETURN_EXCEEDS_REDEEMED, () -> orders.returnPoints(reservation,
                new OrderPointsReturnRequest(id("cmd-ret-2"), user, order, id("leg-2"), id("refund-2"), 301L, 30_100L)));
        orders.returnPoints(reservation, new OrderPointsReturnRequest(id("cmd-ret-3"), user, order, id("leg-2"), id("refund-3"), 300L, 30_000L));
        rejected(OrderLoyaltyErrorCode.RETURN_EXCEEDS_REDEEMED, () -> orders.returnPoints(reservation,
                new OrderPointsReturnRequest(id("cmd-ret-4"), user, order, id("leg-3"), id("refund-4"), 1L, 100L)));
        assertThat(account.getUsedPoints()).isZero();
        assertThat(holds.get(reservation).getReturnedPoints()).isEqualTo(500L);
        assertThat(rows.stream().filter(r -> "ORDER_RETURN".equals(r.getTransactionType())).mapToLong(PointsTransaction::getPoints))
                .containsExactly(-200L, -300L);
        assertThat(rows).allMatch(r -> order.equals(r.getBookingId()));
    }

    @Test void aRefundReturnsAtMostOnce() {
        committed(500);
        orders.returnPoints(reservation, new OrderPointsReturnRequest(id("cmd-ret-1"), user, order, id("leg-1"), id("refund-1"), 100L, 10_000L));
        rejected(IDEMPOTENCY(), () -> orders.returnPoints(reservation,
                new OrderPointsReturnRequest(id("cmd-ret-2"), user, order, id("leg-1"), id("refund-1"), 100L, 10_000L)));
        rejected(IDEMPOTENCY(), () -> orders.returnPoints(reservation,
                new OrderPointsReturnRequest(id("cmd-ret-1"), user, order, id("leg-1"), id("refund-1"), 101L, 10_000L)));
        assertThat(account.getUsedPoints()).isEqualTo(400L);
    }

    @Test void aReturnReplayedForAnotherLegIsAConflict() {
        committed(500);
        var first = new OrderPointsReturnRequest(id("cmd-ret"), user, order, id("leg-1"), id("refund-1"), 100L, 10_000L);
        orders.returnPoints(reservation, first);
        assertThat(receipts.get("order:" + id("cmd-ret")).getParentRef()).isEqualTo(reservation + "|" + id("leg-1"));
        rejected(IDEMPOTENCY(), () -> orders.returnPoints(reservation,
                new OrderPointsReturnRequest(id("cmd-ret"), user, order, id("leg-2"), id("refund-1"), 100L, 10_000L)));
        assertThat(orders.returnPoints(reservation, first).returnedPoints()).isEqualTo(100L);
        assertThat(account.getUsedPoints()).isEqualTo(400L);
    }

    @Test void onlyCommittedPointsCanBeReturned() {
        orders.reserve(reserveRequest(id("cmd-reserve"), reservation, 500));
        rejected(OrderLoyaltyErrorCode.RESERVATION_NOT_COMMITTED, () -> orders.returnPoints(reservation,
                new OrderPointsReturnRequest(id("cmd-ret"), user, order, id("leg-1"), id("refund-1"), 100L, 10_000L)));
        assertThat(account.getUsedPoints()).isZero();
    }

    // ---- earn

    @Test void earnPerLegIsAppliedOnce() {
        var request = earnRequest(id("cmd-earn"), 588_000);
        assertThat(orders.earn(id("leg-1"), request)).isEqualTo(new OrderPointsEarnResponse(id("cmd-earn"), order, id("leg-1"), 588));
        when(rates.getEarnConversionRate()).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
        assertThat(orders.earn(id("leg-1"), request).earnedPoints()).isEqualTo(588L);
        rejected(IDEMPOTENCY(), () -> orders.earn(id("leg-1"), earnRequest(id("cmd-earn-2"), 588_000)));
        rejected(IDEMPOTENCY(), () -> orders.earn(id("leg-1"), earnRequest(id("cmd-earn"), 588_001)));
        assertThat(account.getTotalPoints()).isEqualTo(1588L);
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.getBookingId()).isEqualTo(order);
            assertThat(row.getTransactionType()).isEqualTo("ORDER_EARN");
        });
        assertThat(receipts.get("order:" + id("cmd-earn")).getBookingId()).isEqualTo(id("leg-1"));
    }

    @Test void legsOfOneOrderEarnIndependently() {
        orders.earn(id("leg-1"), earnRequest(id("cmd-earn-1"), 100_000));
        orders.earn(id("leg-2"), earnRequest(id("cmd-earn-2"), 50_000));
        assertThat(account.getTotalPoints()).isEqualTo(1150L);
    }

    @Test void zeroNetEarnNeedsNoRateButStillSettlesTheLeg() {
        when(rates.getEarnConversionRate()).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
        assertThat(orders.earn(id("leg-1"), earnRequest(id("cmd-earn"), 0)).earnedPoints()).isZero();
        verify(rates, never()).getEarnConversionRate();
        assertThat(receipts.get("order:" + id("cmd-earn")).getResultPoints()).isZero();
        assertThat(rows).isEmpty();
        rejected(IDEMPOTENCY(), () -> orders.earn(id("leg-1"), earnRequest(id("cmd-earn-2"), 0)));
    }

    @Test void earnWithoutARateFailsClosed() {
        when(rates.getEarnConversionRate()).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
        rejected(OrderLoyaltyErrorCode.DEPENDENCY_UNAVAILABLE, () -> orders.earn(id("leg-1"), earnRequest(id("cmd"), 100_000)));
        assertThat(receipts).isEmpty();
        assertThat(account.getTotalPoints()).isEqualTo(1000L);
    }

    // ---- ordering and isolation from booking flows

    @Test void ratesAreReadOutsideTheTransactionAndCorrelationIsLockedBeforeTheAccount() {
        assertThat(OrderLoyaltyService.class.isAnnotationPresent(org.springframework.transaction.annotation.Transactional.class)).isFalse();
        for (var method : OrderLoyaltyService.class.getDeclaredMethods()) {
            assertThat(method.isAnnotationPresent(org.springframework.transaction.annotation.Transactional.class)).as(method.getName()).isFalse();
        }
        var sequence = inOrder(rates, lock, commands);
        orders.reserve(reserveRequest(id("cmd-reserve"), reservation, 100));
        sequence.verify(rates).getRedemptionConversionRate();
        sequence.verify(lock).acquire(reservation, user);
        sequence.verify(commands).findById("order:" + id("cmd-reserve"));
        orders.returnPoints(reservation, returnAfterCommit());
        verify(lock, times(3)).acquire(reservation, user);
        orders.earn(id("leg-1"), earnRequest(id("cmd-earn"), 1000));
        verify(lock).acquire(id("leg-1"), user);
    }

    @Test void bookingCommandsRejectOrderReservationIds() {
        orders.reserve(reserveRequest(id("cmd-reserve"), reservation, 500));
        conflict(() -> bookings.reserve(new ReservePointsRequest(user, reservation, 500L, new BigDecimal("1000000"), later())));
        conflict(() -> bookings.usePoints(ApplyPointsRequest.builder().userId(user).bookingId(reservation).pointsToUse(500L)
                .expectedDiscountAmount(new BigDecimal("50000")).build()));
        conflict(() -> bookings.refundPoints(user, reservation));
        conflict(() -> bookings.earnPoints(user, reservation, new BigDecimal("100000")));
        assertThat(holds.get(reservation).getState()).isEqualTo(PointsReservationState.HELD);
        assertThat(account.getUsedPoints()).isZero();
        assertThat(account.getTotalPoints()).isEqualTo(1000L);
    }

    @Test void bookingRecoveryNeverReleasesAnOrderReservation() {
        orders.reserve(reserveRequest(id("cmd-reserve"), reservation, 500));
        holds.get(reservation).setHoldExpiresAt(Instant.now().minusSeconds(3600));
        bookings.reconcileReservation(reservation, user, "MISSING");
        assertThat(holds.get(reservation).getState()).isEqualTo(PointsReservationState.HELD);
        assertThat(receipts.keySet()).containsExactly("order:" + id("cmd-reserve"));
    }

    @Test void bookingLedgerGuardsIgnoreOrderRows() {
        committed(500);
        orders.earn(id("leg-1"), earnRequest(id("cmd-earn"), 100_000));
        orders.returnPoints(reservation, new OrderPointsReturnRequest(id("cmd-ret"), user, order, id("leg-1"), id("refund-1"), 100L, 10_000L));
        // Order rows share the order ID column; without filtering they would read as an ambiguous legacy booking ledger.
        var earned = bookings.earnPoints(user, order, new BigDecimal("10000"));
        assertThat(earned.getAwardedPoints()).isEqualTo(10L);
        bookings.refundPoints(user, order);
        assertThat(rows.stream().filter(r -> "REVERSE_EARN".equals(r.getTransactionType())).mapToLong(PointsTransaction::getPoints)).containsExactly(10L);
        assertThat(rows.stream().noneMatch(r -> "REVERSE_USE".equals(r.getTransactionType()))).isTrue();
        assertThat(account.getUsedPoints()).isEqualTo(400L);
    }

    // ---- helpers

    OrderPointsReturnRequest returnAfterCommit() {
        orders.commit(reservation, new OrderPointsCommitRequest(id("cmd-commit"), user, order, 100L, 10_000L));
        return new OrderPointsReturnRequest(id("cmd-ret"), user, order, id("leg-1"), id("refund-1"), 100L, 10_000L);
    }

    void committed(long points) {
        orders.reserve(reserveRequest(id("cmd-reserve"), reservation, points));
        orders.commit(reservation, new OrderPointsCommitRequest(id("cmd-commit"), user, order, points, points * 100));
    }

    OrderPointsReserveRequest reserveRequest(UUID commandId, UUID reservationId, long points) {
        return new OrderPointsReserveRequest(commandId, user, order, reservationId, points, 1_000_000L, later());
    }

    OrderPointsEarnRequest earnRequest(UUID commandId, long netAmount) {
        return new OrderPointsEarnRequest(commandId, user, order, netAmount);
    }

    static final Instant DEADLINE = Instant.now().plusSeconds(1800);
    static Instant later() { return DEADLINE; }

    static DataIntegrityViolationException integrityViolation(String constraint) {
        return new DataIntegrityViolationException("could not execute statement",
                new org.hibernate.exception.ConstraintViolationException("violation", new java.sql.SQLException("23505"), constraint));
    }

    static OrderLoyaltyErrorCode IDEMPOTENCY() { return OrderLoyaltyErrorCode.IDEMPOTENCY_CONFLICT; }

    double count(String type, String outcome) {
        var counter = metrics.find(OrderLoyaltyService.METRIC).tag("type", type).tag("outcome", outcome).counter();
        return counter == null ? 0 : counter.count();
    }

    static void rejected(OrderLoyaltyErrorCode code, Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(OrderLoyaltyException.class, error -> assertThat(error.code()).isEqualTo(code));
    }

    static void conflict(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(409));
    }
}
