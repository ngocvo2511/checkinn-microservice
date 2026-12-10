package com.example.userservice.service;
import static com.example.userservice.contract.TestIds.*;

import com.example.userservice.dto.ApplyPointsRequest;
import com.example.userservice.model.*;
import com.example.userservice.repository.*;
import com.example.userservice.regulations.RegulationClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.math.BigDecimal;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class LoyaltyPointsServiceTest {
    static final ReviewRewardSubject HOTEL = ReviewRewardSubject.HOTEL_BOOKING, LEG = ReviewRewardSubject.ORDER_LEG;
    final UUID user = UUID.randomUUID();
    final LoyaltyPointsRepository accounts = mock(LoyaltyPointsRepository.class);
    final PointsTransactionRepository ledger = mock(PointsTransactionRepository.class);
    final LoyaltyCommandRepository commands = mock(LoyaltyCommandRepository.class);
    final RegulationClient rates = mock(RegulationClient.class);
    final List<PointsTransaction> rows = new ArrayList<>();
    final Map<String, LoyaltyCommand> receipts = new HashMap<>();
    final Map<UUID, PointsReservation> holds = new HashMap<>();
    final PointsReservationRepository reservations = mock(PointsReservationRepository.class);
    final LoyaltyPoints account = LoyaltyPoints.builder().id(UUID.randomUUID()).userId(user)
            .totalPoints(1000L).usedPoints(0L).availablePoints(1000L).build();
    final LoyaltyCommandLock lock = mock(LoyaltyCommandLock.class);
    final LoyaltyPointsService service = new LoyaltyPointsService(accounts, ledger, rates, commands, lock, reservations);
    final ReviewRewardService rewards = new ReviewRewardService(service, rates);

    @BeforeEach void setup() {
        when(accounts.findByUserId(user)).thenReturn(Optional.of(account));
        when(accounts.findAllByUserId(user)).thenReturn(List.of(account));
        when(accounts.save(any())).thenAnswer(call -> call.getArgument(0));
        when(ledger.findByBookingId(any())).thenAnswer(call -> rows.stream()
                .filter(row -> Objects.equals(row.getBookingId(), call.getArgument(0))).toList());
        when(ledger.save(any())).thenAnswer(call -> { PointsTransaction row = call.getArgument(0); rows.add(row); return row; });
        when(commands.existsById(any())).thenAnswer(call -> receipts.containsKey(call.getArgument(0)));
        when(commands.findById(any())).thenAnswer(call -> Optional.ofNullable(receipts.get(call.getArgument(0))));
        when(commands.save(any())).thenAnswer(call -> { LoyaltyCommand receipt = call.getArgument(0); receipts.put(receipt.getCommandKey(), receipt); return receipt; });
        when(reservations.findById(any())).thenAnswer(call -> Optional.ofNullable(holds.get(call.getArgument(0))));
        when(reservations.save(any())).thenAnswer(call -> { PointsReservation hold = call.getArgument(0); holds.put(hold.getBookingId(), hold); return hold; });
        when(reservations.sumHeldByUserId(any())).thenAnswer(call -> holds.values().stream()
                .filter(hold -> hold.getUserId().equals(call.getArgument(0)) && hold.getState() == PointsReservationState.HELD)
                .mapToLong(PointsReservation::getPoints).sum());
        when(rates.getEarnConversionRate()).thenReturn(new BigDecimal("100"));
        when(rates.getRedemptionConversionRate()).thenReturn(new BigDecimal("500"));
    }

    @Test void earnReplayDoesNotAwardAgainEvenWhenRateChanges() {
        service.earnPoints(user, id("booking"), new BigDecimal("10000"));
        when(rates.getEarnConversionRate()).thenReturn(new BigDecimal("1000"));
        var replay = service.earnPoints(user, id("booking"), new BigDecimal("10000.00"));
        assertThat(replay.getTotalPoints()).isEqualTo(1100L);
        assertThat(replay.getAwardedPoints()).isEqualTo(100L);
        assertThat(rows).hasSize(1);
    }

    @Test void readSeparatesHeldPointsFromUsedPoints() {
        held("pending", 600);
        var balance = service.getLoyaltyPoints(user);
        assertThat(balance.getAvailablePoints()).isEqualTo(400L);
        assertThat(balance.getReservedPoints()).isEqualTo(600L);
        assertThat(balance.getUsedPoints()).isZero();
    }

    @Test void pendingBookingHoldCannotFundAnotherQuote() {
        held("pending", 600);
        assertThatThrownBy(() -> service.quote(new com.example.userservice.dto.PointsQuoteRequest(user, 500L, new BigDecimal("1000000"))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void directRedemptionCannotConsumeAnotherBookingsHold() {
        held("pending", 600);
        assertThatThrownBy(() -> service.usePoints(use("other", 500))).isInstanceOf(IllegalArgumentException.class);
        assertThat(account.getUsedPoints()).isZero();
    }

    PointsReservation held(String booking, long points) {
        var hold = PointsReservation.builder().bookingId(id(booking)).userId(user).requestedPoints(points)
                .totalAmount(new BigDecimal("1000000")).points(points).discountAmount(BigDecimal.valueOf(points * 500))
                .redemptionRate(new BigDecimal("500")).state(PointsReservationState.HELD)
                .holdExpiresAt(java.time.Instant.now().plusSeconds(300)).nextCheckAt(java.time.Instant.now().plusSeconds(300)).build();
        holds.put(id(booking), hold);
        return hold;
    }

    @Test void reserveBindsQuoteAndCannotBeDuplicatedOrOverbooked() {
        var deadline = java.time.Instant.now().plusSeconds(300);
        var request = new com.example.userservice.dto.ReservePointsRequest(user, id("first"), 600L, new BigDecimal("1000000"), deadline);
        var reserved = service.reserve(request);
        assertThat(reserved.pointsToUse()).isEqualTo(600L);
        assertThat(service.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(400L);
        when(rates.getRedemptionConversionRate()).thenThrow(new IllegalStateException("Rate unavailable"));
        assertThat(service.reserve(request)).isEqualTo(reserved);
        assertThat(holds).hasSize(1);
        assertThat(rows).isEmpty();
        doReturn(new BigDecimal("500")).when(rates).getRedemptionConversionRate();
        assertThatThrownBy(() -> service.reserve(new com.example.userservice.dto.ReservePointsRequest(user, id("second"), 600L,
                new BigDecimal("1000000"), deadline))).isInstanceOf(IllegalArgumentException.class);
        conflict(() -> service.reserve(new com.example.userservice.dto.ReservePointsRequest(user, id("first"), 601L,
                new BigDecimal("1000000"), deadline)));
    }

    @Test void reservedRateSnapshotSurvivesRateChangeAndOutageThroughPaymentAndReplay() {
        var request = new com.example.userservice.dto.ReservePointsRequest(user, id("versioned"), 900L,
                new BigDecimal("1000000"), java.time.Instant.now().plusSeconds(300));
        when(rates.getRedemptionConversionRate()).thenReturn(new BigDecimal("700"));
        var quote = service.reserve(request);
        assertThat(quote.pointsToUse()).isEqualTo(714L);
        when(rates.getRedemptionConversionRate()).thenReturn(new BigDecimal("900"));
        assertThat(service.reserve(request)).isEqualTo(quote);
        var apply = use("versioned", 714); apply.setExpectedDiscountAmount(new BigDecimal("499800"));
        assertThat(service.usePoints(apply)).isEqualByComparingTo("499800");
        when(rates.getRedemptionConversionRate()).thenThrow(new IllegalStateException("Regulations unavailable"));
        assertThat(service.usePoints(apply)).isEqualByComparingTo("499800");
        assertThat(account.getUsedPoints()).isEqualTo(714L);
        assertThat(rows).hasSize(1);
    }

    @Test void commitConvertsHoldToUseOnceEvenAfterDeadlineWithoutChangingSpendableBalance() {
        var held = held("booking", 600);
        held.setHoldExpiresAt(java.time.Instant.now().minusSeconds(1));
        var request = use("booking", 600); request.setExpectedDiscountAmount(new BigDecimal("300000"));
        assertThat(service.usePoints(request)).isEqualByComparingTo("300000");
        assertThat(service.usePoints(request)).isEqualByComparingTo("300000");
        assertThat(held.getState()).isEqualTo(PointsReservationState.COMMITTED);
        assertThat(account.getUsedPoints()).isEqualTo(600L);
        assertThat(service.getLoyaltyPoints(user).getReservedPoints()).isZero();
        assertThat(service.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(400L);
        assertThat(rows).hasSize(1);
        service.reconcileReservation(id("booking"), user, "MISSING");
        assertThat(account.getUsedPoints()).isEqualTo(600L);
        assertThat(receipts).doesNotContainKey("booking|CANCEL");
    }

    @Test void heldSnapshotCannotBeChangedOrEarnedBeforeCommit() {
        held("booking", 600);
        var request = use("booking", 600); request.setExpectedDiscountAmount(new BigDecimal("300001"));
        conflict(() -> service.usePoints(request));
        conflict(() -> service.earnPoints(user, id("booking"), BigDecimal.TEN));
        assertThat(account.getUsedPoints()).isZero();
        assertThat(service.getLoyaltyPoints(user).getReservedPoints()).isEqualTo(600L);
    }

    @Test void cancelHeldPointsReleasesWithoutCreatingAUseEntryAndBlocksLateReserve() {
        var held = held("booking", 600);
        service.refundPoints(user, id("booking"));
        service.refundPoints(user, id("booking"));
        assertThat(held.getState()).isEqualTo(PointsReservationState.CANCELLED);
        assertThat(service.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(1000L);
        assertThat(rows).isEmpty();
        conflict(() -> service.reserve(new com.example.userservice.dto.ReservePointsRequest(user, id("booking"), 600L,
                new BigDecimal("1000000"), held.getHoldExpiresAt())));
    }

    @Test void expiredHoldRequiresAuthoritativeMissingOrCancelledBookingBeforeRelease() {
        var held = held("booking", 600);
        held.setHoldExpiresAt(java.time.Instant.now().minusSeconds(10));
        service.reconcileReservation(id("booking"), user, "ACTIVE");
        service.reconcileReservation(id("booking"), user, "UNKNOWN");
        assertThat(held.getState()).isEqualTo(PointsReservationState.HELD);
        assertThat(held.getNextCheckAt()).isAfter(java.time.Instant.now());
        assertThat(service.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(400L);
        service.reconcileReservation(id("booking"), user, "MISSING");
        assertThat(held.getState()).isEqualTo(PointsReservationState.CANCELLED);
        assertThat(service.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(1000L);
    }

    @Test void existingReservationRemainsHonouredIfAnotherEarningReversalCreatesDebt() {
        account.setTotalPoints(0L);
        service.earnPoints(user, id("earned-here"), new BigDecimal("2000"));
        service.reserve(new com.example.userservice.dto.ReservePointsRequest(user, id("held-elsewhere"), 15L,
                new BigDecimal("1000000"), java.time.Instant.now().plusSeconds(300)));
        service.refundPoints(user, id("earned-here"));
        var request = use("held-elsewhere", 15); request.setExpectedDiscountAmount(new BigDecimal("7500"));
        assertThat(service.usePoints(request)).isEqualByComparingTo("7500");
        assertThat(service.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(-15L);
    }

    @Test void changedEarnPayloadCannotReuseCommand() {
        service.earnPoints(user, id("booking"), new BigDecimal("10000"));
        conflict(() -> service.earnPoints(user, id("booking"), new BigDecimal("10001")));
        assertThat(account.getTotalPoints()).isEqualTo(1100L);
    }

    @Test void useReplayReturnsOriginalDiscountAndDoesNotDebitAgain() {
        assertThat(service.usePoints(use("booking", 2))).isEqualByComparingTo("1000");
        when(rates.getRedemptionConversionRate()).thenReturn(new BigDecimal("700"));
        assertThat(service.usePoints(use("booking", 2))).isEqualByComparingTo("1000");
        assertThat(account.getUsedPoints()).isEqualTo(2L);
        assertThat(rows).hasSize(1);
        conflict(() -> service.usePoints(use("booking", 3)));
    }

    @Test void cancellationReversesEarnAndUseOnlyOnceAndBlocksLateCommands() {
        service.earnPoints(user, id("booking"), new BigDecimal("2000"));
        service.usePoints(use("booking", 10));
        service.refundPoints(user, id("booking"));
        service.refundPoints(user, id("booking"));
        assertThat(account.getTotalPoints()).isEqualTo(1000L);
        assertThat(account.getUsedPoints()).isZero();
        assertThat(service.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(1000L);
        conflict(() -> service.earnPoints(user, id("booking"), new BigDecimal("2000")));
        conflict(() -> service.usePoints(use("booking", 10)));
    }

    @Test void cancellationBeforeAnyAwardLeavesATombstone() {
        service.refundPoints(user, id("booking"));
        conflict(() -> service.earnPoints(user, id("booking"), new BigDecimal("2000")));
        assertThat(account.getTotalPoints()).isEqualTo(1000L);
    }

    @Test void crossUserCommandCannotReverseAnotherUsersLedger() {
        rows.add(PointsTransaction.builder().bookingId(id("booking")).userId(UUID.randomUUID())
                .transactionType("EARN").points(20L).build());
        conflict(() -> service.refundPoints(user, id("booking")));
        assertThat(account.getTotalPoints()).isEqualTo(1000L);
    }

    @Test void ambiguousLegacyLedgerRequiresReconciliation() {
        for (int i = 0; i < 2; i++) rows.add(PointsTransaction.builder().bookingId(id("booking")).userId(user)
                .transactionType("EARN").points(20L).build());
        conflict(() -> service.refundPoints(user, id("booking")));
        assertThat(account.getTotalPoints()).isEqualTo(1000L);
    }

    @Test void readOfMissingAccountDoesNotCreateOne() {
        service.getLoyaltyPoints(UUID.randomUUID());
        verify(accounts, never()).save(any());
    }

    @Test void invalidCommandInputDoesNotWrite() {
        assertThatThrownBy(() -> service.earnPoints(user, null, BigDecimal.TEN)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.earnPoints(user, id("booking"), new BigDecimal("-1"))).isInstanceOf(IllegalArgumentException.class);
        verify(accounts, never()).save(any());
        verify(ledger, never()).save(any());
    }

    @Test void quoteCapsWholePointsUsingRegulationsWithoutDebiting() {
        when(rates.getRedemptionConversionRate()).thenReturn(new BigDecimal("700"));
        var quote = service.quote(new com.example.userservice.dto.PointsQuoteRequest(user, 900L, new BigDecimal("1000000")));
        assertThat(quote.pointsToUse()).isEqualTo(714L);
        assertThat(quote.discountAmount()).isEqualByComparingTo("499800");
        assertThat(quote.redemptionRate()).isEqualByComparingTo("700");
        assertThat(account.getUsedPoints()).isZero();
        assertThat(service.quote(new com.example.userservice.dto.PointsQuoteRequest(user, Long.MAX_VALUE, new BigDecimal("1")))
                .pointsToUse()).isZero();
        verify(accounts, never()).save(any());
    }

    @Test void bookingSnapshotIsUsedEvenAfterRateChanges() {
        var request = use("booking", 10);
        request.setExpectedDiscountAmount(new BigDecimal("5000"));
        when(rates.getRedemptionConversionRate()).thenThrow(new IllegalStateException("Regulations unavailable"));
        assertThat(service.usePoints(request)).isEqualByComparingTo("5000");
        assertThat(service.usePoints(request)).isEqualByComparingTo("5000");
        request.setExpectedDiscountAmount(new BigDecimal("6000"));
        conflict(() -> service.usePoints(request));
        assertThat(account.getUsedPoints()).isEqualTo(10L);
    }

    @Test void zeroEarningStillHasAnImmutableCommandReceipt() {
        service.earnPoints(user, id("small"), BigDecimal.ONE);
        when(rates.getEarnConversionRate()).thenReturn(new BigDecimal("0.1"));
        assertThat(service.earnPoints(user, id("small"), BigDecimal.ONE).getAwardedPoints()).isZero();
        assertThat(account.getTotalPoints()).isEqualTo(1000L);
        assertThat(rows).hasSize(1);
    }

    @Test void reversalPreservesDebtForPointsAlreadySpentElsewhere() {
        account.setTotalPoints(0L);
        service.earnPoints(user, id("earned-here"), new BigDecimal("2000"));
        service.usePoints(use("spent-elsewhere", 15));
        service.refundPoints(user, id("earned-here"));
        assertThat(service.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(-15L);
        assertThatThrownBy(() -> service.usePoints(use("another-booking", 1))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void duplicateLegacyAccountsAreNotMergedAutomatically() {
        when(accounts.findAllByUserId(user)).thenReturn(List.of(account, account));
        conflict(() -> service.getLoyaltyPoints(user));
        verify(accounts, never()).save(any());
    }

    @Test void ambiguousLegacyLedgerCannotFundNewBookingsOrAccumulateNewEarnings() {
        when(ledger.hasAmbiguousEarningOrUse(user)).thenReturn(true);
        conflict(() -> service.quote(new com.example.userservice.dto.PointsQuoteRequest(user, 1L, new BigDecimal("10000"))));
        conflict(() -> service.usePoints(use("new", 1)));
        conflict(() -> service.earnPoints(user, id("new"), new BigDecimal("10000")));
        assertThat(service.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(1000L);
        assertThat(rows).isEmpty();
        verify(accounts, never()).save(any());
    }

    @Test void existingReceiptsAndBackedHoldsRemainUsableWhenLegacyAccountNeedsReview() {
        service.earnPoints(user, id("receipted"), new BigDecimal("100"));
        held("backed", 10);
        when(ledger.hasAmbiguousEarningOrUse(user)).thenReturn(true);
        assertThat(service.earnPoints(user, id("receipted"), new BigDecimal("100")).getAwardedPoints()).isEqualTo(1L);
        var request = use("backed", 10); request.setExpectedDiscountAmount(new BigDecimal("5000"));
        assertThat(service.usePoints(request)).isEqualByComparingTo("5000");
        service.refundPoints(user, id("backed"));
        assertThat(account.getUsedPoints()).isZero();
        assertThat(account.getTotalPoints()).isEqualTo(1001L);
    }

    @Test void firstReviewGrantAddsTheRewardOnceAndReplaysReportTheExistingGrant() {
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        assertThat(rewards.grantReviewReward(user, id("reviewed"), HOTEL)).isEqualTo(granted(20));
        when(rates.getReviewRewardPoints()).thenReturn(50L);
        assertThat(rewards.grantReviewReward(user, id("reviewed"), HOTEL))
                .isEqualTo(new ReviewRewardOutcome(ReviewRewardOutcome.Kind.ALREADY_GRANTED, 20));
        assertThat(account.getTotalPoints()).isEqualTo(1020L);
        assertThat(account.getAvailablePoints()).isEqualTo(1020L);
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.getTransactionType()).isEqualTo("REVIEW_REWARD");
            assertThat(row.getPoints()).isEqualTo(20L);
            assertThat(row.getBookingId()).isEqualTo(id("reviewed"));
        });
        assertThat(receipts.get(id("reviewed") + "|REVIEW").getResultPoints()).isEqualTo(20L);
    }

    @Test void reviewGrantForABookingKeyHeldByAnotherUserIsALedgerConflict() {
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        rewards.grantReviewReward(user, id("reviewed"), HOTEL);
        UUID other = UUID.randomUUID();
        conflict(() -> rewards.grantReviewReward(other, id("reviewed"), HOTEL));
        conflict(() -> rewards.revokeReviewReward(other, id("reviewed"), HOTEL));
        assertThat(account.getTotalPoints()).isEqualTo(1020L);
        assertThat(rows).hasSize(1);
        verify(accounts, never()).findAllByUserId(other);
    }

    @Test void rewardOffRecordsAZeroReceiptThatEnablingTheRewardLaterNeverTopsUp() {
        when(rates.getReviewRewardPoints()).thenReturn(0L);
        assertThat(rewards.grantReviewReward(user, id("early"), HOTEL)).isEqualTo(granted(0));
        assertThat(receipts.get(id("early") + "|REVIEW").getResultPoints()).isZero();
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        assertThat(rewards.grantReviewReward(user, id("early"), HOTEL))
                .isEqualTo(new ReviewRewardOutcome(ReviewRewardOutcome.Kind.ALREADY_GRANTED, 0));
        assertThat(rows).isEmpty();
        assertThat(account.getTotalPoints()).isEqualTo(1000L);
        verify(accounts, never()).save(any());
    }

    @Test void unreadableRewardAmountRecordsNothingAndTakesNoLock() {
        when(rates.getReviewRewardPoints()).thenThrow(new com.example.userservice.regulations.RegulationUnavailableException("synthetic"));
        assertThatThrownBy(() -> rewards.grantReviewReward(user, id("outage"), HOTEL))
                .isInstanceOf(com.example.userservice.regulations.RegulationUnavailableException.class);
        assertThat(receipts).isEmpty();
        assertThat(rows).isEmpty();
        verify(lock, never()).acquire(any(), any());
        verify(accounts, never()).save(any());
    }

    @Test void revokingAnAvailableRewardRestoresTheBalanceOnce() {
        account.setTotalPoints(50L); account.setAvailablePoints(50L);
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        rewards.grantReviewReward(user, id("reviewed"), HOTEL);
        assertThat(service.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(70L);
        assertThat(rewards.revokeReviewReward(user, id("reviewed"), HOTEL))
                .isEqualTo(new ReviewRewardOutcome(ReviewRewardOutcome.Kind.REVOKED, 20));
        assertThat(rewards.revokeReviewReward(user, id("reviewed"), HOTEL))
                .isEqualTo(new ReviewRewardOutcome(ReviewRewardOutcome.Kind.ALREADY_REVOKED, 20));
        assertThat(service.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(50L);
        assertThat(rows).extracting(PointsTransaction::getTransactionType).containsExactly("REVIEW_REWARD", "REVERSE_REVIEW_REWARD");
        assertThat(rows.get(1).getPoints()).isEqualTo(20L);
    }

    @Test void revokingASpentRewardLeavesDebtThatBlocksRedemptionUntilLaterEarningsRepayIt() {
        account.setTotalPoints(0L); account.setAvailablePoints(0L);
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        rewards.grantReviewReward(user, id("reviewed"), HOTEL);
        service.usePoints(use("spent", 20));
        rewards.revokeReviewReward(user, id("reviewed"), HOTEL);
        assertThat(account.getAvailablePoints()).isEqualTo(-20L);
        assertThat(service.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(-20L);
        assertThatThrownBy(() -> service.usePoints(use("blocked", 1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.quote(new com.example.userservice.dto.PointsQuoteRequest(user, 1L, new BigDecimal("1000000"))))
                .isInstanceOf(IllegalArgumentException.class);
        service.earnPoints(user, id("later-stay"), new BigDecimal("5000"));
        assertThat(service.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(30L);
    }

    @Test void revokingAZeroPointGrantChangesNoBalanceButStillBlocksAnyLaterGrant() {
        when(rates.getReviewRewardPoints()).thenReturn(0L);
        rewards.grantReviewReward(user, id("early"), HOTEL);
        assertThat(rewards.revokeReviewReward(user, id("early"), HOTEL))
                .isEqualTo(new ReviewRewardOutcome(ReviewRewardOutcome.Kind.NOTHING_TO_REVOKE, 0));
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        assertThat(rewards.grantReviewReward(user, id("early"), HOTEL)).isEqualTo(blocked());
        assertThat(rows).isEmpty();
        assertThat(account.getTotalPoints()).isEqualTo(1000L);
        verify(accounts, never()).save(any());
    }

    @Test void revocationDeliveredBeforeItsGrantLeavesATombstoneThatBlocksTheGrant() {
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        assertThat(rewards.revokeReviewReward(user, id("overtaken"), HOTEL))
                .isEqualTo(new ReviewRewardOutcome(ReviewRewardOutcome.Kind.NOTHING_TO_REVOKE, 0));
        assertThat(receipts).containsKey(id("overtaken") + "|REVIEW_REVOKE");
        assertThat(rewards.grantReviewReward(user, id("overtaken"), HOTEL)).isEqualTo(blocked());
        assertThat(rows).isEmpty();
        assertThat(receipts).doesNotContainKey(id("overtaken") + "|REVIEW");
        verify(rates, never()).getReviewRewardPoints();
    }

    @Test void rewrittenReviewAfterRevocationEarnsNothing() {
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        rewards.grantReviewReward(user, id("rewritten"), HOTEL);
        rewards.revokeReviewReward(user, id("rewritten"), HOTEL);
        assertThat(rewards.grantReviewReward(user, id("rewritten"), HOTEL)).isEqualTo(blocked());
        assertThat(account.getTotalPoints()).isEqualTo(1000L);
        assertThat(rows).hasSize(2);
    }

    @Test void revokeThatWinsTheBookingLockAfterTheGrantReadTheAmountStillBlocksTheGrant() {
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        var raced = new java.util.concurrent.atomic.AtomicBoolean();
        doAnswer(call -> {
            if (raced.compareAndSet(false, true)) rewards.revokeReviewReward(user, id("race"), HOTEL);
            return null;
        }).when(lock).acquire(id("race"), user);
        assertThat(rewards.grantReviewReward(user, id("race"), HOTEL)).isEqualTo(blocked());
        verify(rates).getReviewRewardPoints();
        assertThat(rows).isEmpty();
        assertThat(account.getTotalPoints()).isEqualTo(1000L);
        assertThat(receipts.get(id("race") + "|REVIEW_REVOKE").getResultPoints()).isZero();
    }

    @Test void grantThatWinsTheBookingLockIsRevokedByTheWaitingRevocation() {
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        assertThat(rewards.grantReviewReward(user, id("race"), HOTEL)).isEqualTo(granted(20));
        assertThat(rewards.revokeReviewReward(user, id("race"), HOTEL).kind()).isEqualTo(ReviewRewardOutcome.Kind.REVOKED);
        assertThat(account.getTotalPoints()).isEqualTo(1000L);
        var order = inOrder(lock, commands);
        order.verify(lock).acquire(id("race"), user);
        order.verify(commands).save(argThat(receipt -> receipt.getCommandKey().endsWith("|REVIEW")));
        order.verify(lock).acquire(id("race"), user);
        order.verify(commands).save(argThat(receipt -> receipt.getCommandKey().endsWith("|REVIEW_REVOKE")));
    }

    @Test void bookingEarnAfterAReviewGrantSettlesWithoutAnAmbiguousLedger() {
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        rewards.grantReviewReward(user, id("stay"), HOTEL);
        assertThat(service.earnPoints(user, id("stay"), new BigDecimal("10000")).getAwardedPoints()).isEqualTo(100L);
        assertThat(account.getTotalPoints()).isEqualTo(1120L);
    }

    @Test void bookingCancellationReversesOnlyBookingEntriesAndKeepsTheReviewReward() {
        service.earnPoints(user, id("stay"), new BigDecimal("10000"));
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        rewards.grantReviewReward(user, id("stay"), HOTEL);
        service.refundPoints(user, id("stay"));
        assertThat(account.getTotalPoints()).isEqualTo(1020L);
        assertThat(rows).extracting(PointsTransaction::getTransactionType).containsExactly("EARN", "REVIEW_REWARD", "REVERSE_EARN");
        assertThat(rewards.revokeReviewReward(user, id("stay"), HOTEL).kind()).isEqualTo(ReviewRewardOutcome.Kind.REVOKED);
        assertThat(account.getTotalPoints()).isEqualTo(1000L);
    }

    @Test void unknownLedgerTypesStillTripTheLegacyAmbiguityGuard() {
        rows.add(PointsTransaction.builder().userId(user).bookingId(id("legacy")).transactionType("BONUS").points(5L).description("Synthetic").build());
        conflict(() -> service.earnPoints(user, id("legacy"), new BigDecimal("10000")));
        conflict(() -> service.refundPoints(user, id("legacy")));
        assertThat(account.getTotalPoints()).isEqualTo(1000L);
    }

    @Test void reviewGrantForABookingWhoseBookingCommandsBelongToAnotherUserIsALedgerConflict() {
        UUID other = UUID.randomUUID();
        when(accounts.findAllByUserId(other)).thenReturn(List.of());
        service.earnPoints(user, id("stay"), new BigDecimal("10000"));
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        conflict(() -> rewards.grantReviewReward(other, id("stay"), HOTEL));
        assertThat(receipts).doesNotContainKey(id("stay") + "|REVIEW");
        assertThat(rows).hasSize(1);
    }

    @Test void undecidedGrantWithoutAnAmountIsRetryableAndRecordsNothing() {
        assertThatThrownBy(() -> service.grantReviewReward(user, id("unread"), HOTEL, null))
                .isInstanceOf(com.example.userservice.regulations.RegulationUnavailableException.class);
        assertThat(receipts).isEmpty();
        assertThat(rows).isEmpty();
        verify(accounts, never()).save(any());
    }

    @Test void regulationsAreReadOutsideAnyTransaction() throws Exception {
        assertThat(ReviewRewardService.class.isAnnotationPresent(org.springframework.transaction.annotation.Transactional.class)).isFalse();
        for (var method : ReviewRewardService.class.getDeclaredMethods()) {
            assertThat(method.isAnnotationPresent(org.springframework.transaction.annotation.Transactional.class)).as(method.getName()).isFalse();
        }
        var order = inOrder(commands, rates, lock);
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        rewards.grantReviewReward(user, id("ordered"), HOTEL);
        order.verify(commands).existsById(id("ordered") + "|REVIEW_REVOKE");
        order.verify(rates).getReviewRewardPoints();
        order.verify(lock).acquire(id("ordered"), user);
    }

    @Test void legRewardIsGrantedOnceByLegKeyAndRecordsItsSubject() {
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        assertThat(rewards.grantReviewReward(user, id("bus-leg"), LEG)).isEqualTo(granted(20));
        when(rates.getReviewRewardPoints()).thenReturn(50L);
        assertThat(rewards.grantReviewReward(user, id("bus-leg"), LEG))
                .isEqualTo(new ReviewRewardOutcome(ReviewRewardOutcome.Kind.ALREADY_GRANTED, 20));
        assertThat(account.getTotalPoints()).isEqualTo(1020L);
        assertThat(rows).singleElement().satisfies(row -> {
            assertThat(row.getTransactionType()).isEqualTo("REVIEW_REWARD");
            assertThat(row.getBookingId()).isEqualTo(id("bus-leg"));
        });
        var receipt = receipts.get(id("bus-leg") + "|REVIEW");
        assertThat(receipt.getReviewSubject()).isEqualTo(LEG);
        assertThat(receipt.getResultPoints()).isEqualTo(20L);
    }

    @Test void revokingASpentLegRewardLeavesDebtAndTheRewrittenReviewEarnsNothing() {
        account.setTotalPoints(0L); account.setAvailablePoints(0L);
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        rewards.grantReviewReward(user, id("tour-leg"), LEG);
        service.usePoints(use("spent", 20));
        assertThat(rewards.revokeReviewReward(user, id("tour-leg"), LEG))
                .isEqualTo(new ReviewRewardOutcome(ReviewRewardOutcome.Kind.REVOKED, 20));
        assertThat(service.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(-20L);
        assertThat(receipts.get(id("tour-leg") + "|REVIEW_REVOKE").getReviewSubject()).isEqualTo(LEG);
        assertThat(rewards.revokeReviewReward(user, id("tour-leg"), LEG))
                .isEqualTo(new ReviewRewardOutcome(ReviewRewardOutcome.Kind.ALREADY_REVOKED, 20));
        assertThat(rewards.grantReviewReward(user, id("tour-leg"), LEG)).isEqualTo(blocked());
        assertThat(service.getLoyaltyPoints(user).getAvailablePoints()).isEqualTo(-20L);
        assertThat(rows).extracting(PointsTransaction::getTransactionType)
                .containsExactly("REVIEW_REWARD", "USE", "REVERSE_REVIEW_REWARD");
    }

    @Test void bookingRewardAndLegRewardForTheSameUserStayIndependent() {
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        assertThat(rewards.grantReviewReward(user, id("stay"), HOTEL)).isEqualTo(granted(20));
        assertThat(rewards.grantReviewReward(user, id("bus-leg"), LEG)).isEqualTo(granted(20));
        assertThat(account.getTotalPoints()).isEqualTo(1040L);
        assertThat(rewards.revokeReviewReward(user, id("bus-leg"), LEG).kind()).isEqualTo(ReviewRewardOutcome.Kind.REVOKED);
        assertThat(account.getTotalPoints()).isEqualTo(1020L);
        assertThat(rewards.grantReviewReward(user, id("stay"), HOTEL))
                .isEqualTo(new ReviewRewardOutcome(ReviewRewardOutcome.Kind.ALREADY_GRANTED, 20));
        assertThat(receipts).doesNotContainKey(id("stay") + "|REVIEW_REVOKE");
        assertThat(receipts.get(id("stay") + "|REVIEW").getReviewSubject()).isEqualTo(HOTEL);
    }

    @Test void aLegSubjectCannotSettleAHotelBookingKeyOrTheReverse() {
        when(rates.getReviewRewardPoints()).thenReturn(20L);
        rewards.grantReviewReward(user, id("stay"), HOTEL);
        conflict(() -> rewards.grantReviewReward(user, id("stay"), LEG));
        conflict(() -> rewards.revokeReviewReward(user, id("stay"), LEG));
        rewards.grantReviewReward(user, id("bus-leg"), LEG);
        conflict(() -> rewards.revokeReviewReward(user, id("bus-leg"), HOTEL));
        service.earnPoints(user, id("earned-stay"), new BigDecimal("10000"));
        conflict(() -> rewards.grantReviewReward(user, id("earned-stay"), LEG));
        conflict(() -> rewards.revokeReviewReward(user, id("earned-stay"), LEG));
        assertThat(receipts).doesNotContainKeys(id("stay") + "|REVIEW_REVOKE", id("bus-leg") + "|REVIEW_REVOKE",
                id("earned-stay") + "|REVIEW", id("earned-stay") + "|REVIEW_REVOKE");
        assertThat(account.getTotalPoints()).isEqualTo(1140L);
    }

    @Test void preColumnReviewReceiptsCountAsHotelBookings() {
        receipts.put(id("old-stay") + "|REVIEW", LoyaltyCommand.builder().commandKey(id("old-stay") + "|REVIEW").bookingId(id("old-stay"))
                .commandType("REVIEW").userId(user).resultPoints(20L).build());
        account.setTotalPoints(1020L);
        assertThat(rewards.grantReviewReward(user, id("old-stay"), HOTEL))
                .isEqualTo(new ReviewRewardOutcome(ReviewRewardOutcome.Kind.ALREADY_GRANTED, 20));
        conflict(() -> rewards.revokeReviewReward(user, id("old-stay"), LEG));
        assertThat(rewards.revokeReviewReward(user, id("old-stay"), HOTEL).kind()).isEqualTo(ReviewRewardOutcome.Kind.REVOKED);
        assertThat(account.getTotalPoints()).isEqualTo(1000L);
    }

    @Test void reviewCommandWithoutASubjectWritesNothing() {
        assertThatThrownBy(() -> service.grantReviewReward(user, id("bus-leg"), null, 20L)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.revokeReviewReward(user, id("bus-leg"), null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(receipts).isEmpty();
        verify(lock, never()).acquire(any(), any());
    }

    ReviewRewardOutcome granted(long points) { return new ReviewRewardOutcome(ReviewRewardOutcome.Kind.GRANTED, points); }
    ReviewRewardOutcome blocked() { return new ReviewRewardOutcome(ReviewRewardOutcome.Kind.BLOCKED_BY_REVOCATION, 0); }

    ApplyPointsRequest use(String booking, long points) {
        return ApplyPointsRequest.builder().userId(user).bookingId(id(booking)).pointsToUse(points).build();
    }
    void conflict(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ResponseStatusException.class,
                error -> assertThat(error.getStatusCode().value()).isEqualTo(409));
    }
}
