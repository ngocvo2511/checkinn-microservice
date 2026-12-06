package com.example.orderservice.refund;

import com.example.orderservice.config.OrderSagaProperties;
import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundOutcome;
import com.example.orderservice.domain.RefundState;
import com.example.orderservice.event.OrderEvents;
import com.example.orderservice.loyalty.LoyaltyGateway;
import com.example.orderservice.repository.AllocationRepository;
import com.example.orderservice.repository.RefundRepository;
import com.example.orderservice.saga.CommandIds;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.saga.OrderLocks;
import com.example.orderservice.saga.SagaEngine;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Executes REQUESTED refunds through the {@link RefundProvider} (design D10), with the SagaDispatcher lease pattern:
 * a short transaction under the order lock claims the refund (attempts + 1, next attempt at now + lease), the
 * provider call runs with no transaction, and a second transaction applies the answer only if the refund is still
 * claimable under the same attempt number.
 *
 * <p>Once the provider answered UNKNOWN the refund is only queried, never executed again. A call that threw repeats
 * the same call with the same provider command id, which the provider deduplicates. A retryable FAILURE executes
 * again with backoff until the attempt limit, then FAILED; an outcome still unknown at the limit goes
 * REVIEW_REQUIRED and keeps being queried at the longest backoff, so a later provider decision is still applied.
 * FAILED and REVIEW_REQUIRED flag the order for review. An answer that the refund awaits an external decision is
 * known: it is queried again with backoff but never counts toward the limit (retry_attempts) or flags the order.
 *
 * <p>FAILED keeps the allocation's reserved amount: the money is still owed, and releasing it would let another
 * refund of the same allocation exceed its net amount.
 */
@Slf4j
@Component
public class RefundPipeline {

    static final Set<RefundState> CLAIMABLE = EnumSet.of(RefundState.REQUESTED, RefundState.REVIEW_REQUIRED);

    private enum Action { EXECUTE, QUERY }

    private record Claim(UUID refundId, int attempt, Action action, RefundProvider.Command command) {}

    private final RefundRepository refunds;
    private final AllocationRepository allocations;
    private final OrderLocks locks;
    private final SagaEngine engine;
    private final OrderEvents events;
    private final RefundProvider provider;
    private final LoyaltyGateway loyalty;
    private final TransactionTemplate transactions;
    private final OrderSagaProperties properties;
    private final Clock clock;

    public RefundPipeline(RefundRepository refunds, AllocationRepository allocations, OrderLocks locks, SagaEngine engine,
                          OrderEvents events, RefundProvider provider, LoyaltyGateway loyalty,
                          PlatformTransactionManager transactionManager,
                          OrderSagaProperties properties, Clock clock) {
        this.refunds = refunds;
        this.allocations = allocations;
        this.locks = locks;
        this.engine = engine;
        this.events = events;
        this.provider = provider;
        this.loyalty = loyalty;
        this.transactions = new TransactionTemplate(transactionManager);
        this.properties = properties;
        this.clock = clock;
    }

    /** @return the number of provider calls made */
    public int processDue() {
        List<UUID> due = refunds.findDueIds(CLAIMABLE, clock.instant(), PageRequest.of(0, properties.batchSize()));
        int called = 0;
        for (UUID id : due) {
            try {
                if (process(id)) called++;
            } catch (RuntimeException failed) {
                log.error("[REFUND_PIPELINE_FAILED] refund {}: {}", id, failed.getClass().getSimpleName(), failed);
            }
        }
        return called;
    }

    public boolean process(UUID refundId) {
        Claim claim = transactions.execute(status -> claim(refundId));
        if (claim == null) return false;
        RefundProvider.Result result;
        try {
            result = claim.action() == Action.EXECUTE ? provider.execute(claim.command()) : provider.query(claim.command());
        } catch (RuntimeException callFailed) {
            result = null;
            log.warn("[REFUND_PROVIDER_CALL_FAILED] refund {} {}: {}", refundId, claim.action(), callFailed.getClass().getSimpleName());
        }
        RefundProvider.Result answer = result;
        try {
            transactions.executeWithoutResult(status -> complete(claim, answer));
        } catch (RuntimeException applyFailed) {
            log.error("[REFUND_APPLY_FAILED] refund {}: {}", refundId, applyFailed.getClass().getSimpleName(), applyFailed);
            transactions.executeWithoutResult(status -> parkAfterApplyFailure(claim, applyFailed));
        }
        return true;
    }

    private Claim claim(UUID refundId) {
        Optional<LockedOrder> locked = refunds.findOrderIdById(refundId).flatMap(locks::lock);
        if (locked.isEmpty()) return null;
        Refund refund = find(locked.get(), refundId);
        Instant now = clock.instant();
        if (!CLAIMABLE.contains(refund.getState()) || refund.getNextAttemptAt() == null
                || refund.getNextAttemptAt().isAfter(now)) {
            return null;
        }
        refund.setAttempts(refund.getAttempts() + 1);
        refund.setLeaseUntil(now.plus(properties.lease()));
        refund.setNextAttemptAt(refund.getLeaseUntil());
        refunds.save(refund);
        Action action = refund.getLastOutcome() == RefundOutcome.UNKNOWN ? Action.QUERY : Action.EXECUTE;
        return new Claim(refundId, refund.getAttempts(), action, command(refund));
    }

    public static RefundProvider.Command command(Refund refund) {
        return new RefundProvider.Command(CommandIds.refundExecution(refund.getCommandId(), refund.getExecutionNo()),
                refund.getId(), refund.getExecutionNo(), refund.getOrderId(), refund.getPaymentId(), refund.getAmount(),
                refund.getReason());
    }

    private void complete(Claim claim, RefundProvider.Result result) {
        LockedOrder locked = locks.require(refunds.findOrderIdById(claim.refundId()).orElseThrow());
        Refund refund = find(locked, claim.refundId());
        if (!CLAIMABLE.contains(refund.getState()) || refund.getAttempts() != claim.attempt()) return;
        refund.setLeaseUntil(null);

        if (result == null || result.outcome() == null) {
            stillUnknown(locked, refund, (claim.action() == Action.EXECUTE ? "EXECUTE" : "QUERY") + "_CALL_FAILED");
        } else {
            switch (result.outcome()) {
                case SUCCESS -> succeeded(locked, refund, result.externalRef());
                case FAILURE -> failure(locked, refund, result);
                case UNKNOWN -> {
                    refund.setLastOutcome(RefundOutcome.UNKNOWN);
                    if (result.awaitingDecision()) {
                        refund.setLastError(null);
                        refund.setNextAttemptAt(clock.instant().plus(properties.backoff(refund.getAttempts())));
                    } else {
                        stillUnknown(locked, refund, result.reason() == null ? "UNKNOWN" : result.reason());
                    }
                }
            }
        }
        refunds.save(refund);
        if (refund.getState() == RefundState.SUCCEEDED || refund.getState() == RefundState.FAILED) engine.reconcile(locked);
    }

    private void succeeded(LockedOrder locked, Refund refund, String externalRef) {
        Instant now = clock.instant();
        refund.setState(RefundState.SUCCEEDED);
        refund.setLastOutcome(RefundOutcome.SUCCESS);
        refund.setExternalRef(truncate(externalRef, 200));
        refund.setLastError(null);
        refund.setNextAttemptAt(null);
        refund.setCompletedAt(now);
        if (refund.getAllocationId() != null) {
            Allocation allocation = locked.allocations().stream().filter(a -> a.getId().equals(refund.getAllocationId()))
                    .findFirst().orElseThrow(() -> new IllegalStateException("Refund " + refund.getId() + " lost its allocation"));
            allocation.setReservedAmount(allocation.getReservedAmount() - refund.getAmount());
            allocation.setRefundedAmount(allocation.getRefundedAmount() + refund.getAmount());
            if (allocation.getReservedAmount() < 0 || allocation.getRefundedAmount() > allocation.getNetAmount()) {
                throw new IllegalStateException("Refund " + refund.getId() + " would over-refund its allocation");
            }
            allocations.save(allocation);
        }
        // The guest is told about the refund only once its points are back too; the loyalty dispatcher publishes it then.
        if (!loyalty.returnPoints(locked, refund)) events.refundCompleted(locked, refund);
        log.info("[REFUND_SUCCEEDED] refund {} order {}", refund.getId(), refund.getOrderId());
    }

    private void failure(LockedOrder locked, Refund refund, RefundProvider.Result result) {
        String reason = result.reason() == null ? "FAILURE" : result.reason();
        refund.setLastOutcome(RefundOutcome.FAILURE);
        refund.setLastError(truncate(reason, 500));
        if (result.retryable()) refund.setRetryAttempts(refund.getRetryAttempts() + 1);
        if (result.retryable() && refund.getRetryAttempts() < properties.maxAttempts()) {
            refund.setState(RefundState.REQUESTED);
            refund.setNextAttemptAt(clock.instant().plus(properties.backoff(refund.getRetryAttempts())));
            return;
        }
        refund.setState(RefundState.FAILED);
        refund.setNextAttemptAt(null);
        refund.setCompletedAt(clock.instant());
        engine.flagReview(locked, "REFUND_FAILED");
        log.warn("[REFUND_FAILED] refund {} order {} after {} calls", refund.getId(), refund.getOrderId(), refund.getAttempts());
    }

    private void stillUnknown(LockedOrder locked, Refund refund, String error) {
        refund.setLastError(truncate(error, 500));
        refund.setRetryAttempts(refund.getRetryAttempts() + 1);
        if (refund.getRetryAttempts() < properties.maxAttempts()) {
            refund.setNextAttemptAt(clock.instant().plus(properties.backoff(refund.getRetryAttempts())));
            return;
        }
        refund.setNextAttemptAt(clock.instant().plus(properties.retryMax()));
        if (refund.getState() != RefundState.REVIEW_REQUIRED) {
            refund.setState(RefundState.REVIEW_REQUIRED);
            engine.flagReview(locked, "REFUND_RETRY_LIMIT");
            log.warn("[REFUND_REVIEW_REQUIRED] refund {} order {} still unknown after {} attempts", refund.getId(),
                    refund.getOrderId(), refund.getRetryAttempts());
        }
    }

    private void parkAfterApplyFailure(Claim claim, RuntimeException failure) {
        LockedOrder locked = locks.require(refunds.findOrderIdById(claim.refundId()).orElseThrow());
        Refund refund = find(locked, claim.refundId());
        if (!CLAIMABLE.contains(refund.getState()) || refund.getAttempts() != claim.attempt()) return;
        refund.setLeaseUntil(null);
        refund.setLastError(truncate("APPLY_FAILED " + failure.getClass().getSimpleName(), 500));
        refund.setState(RefundState.REVIEW_REQUIRED);
        refund.setNextAttemptAt(clock.instant().plus(properties.retryMax()));
        refunds.save(refund);
        engine.flagReview(locked, "REFUND_APPLY_FAILED");
    }

    private static Refund find(LockedOrder locked, UUID refundId) {
        return locked.refunds().stream().filter(r -> r.getId().equals(refundId)).findFirst()
                .orElseThrow(() -> new IllegalStateException("Refund " + refundId + " is not part of order " + locked.id()));
    }

    private static String truncate(String value, int max) {
        if (value == null) return null;
        return value.length() > max ? value.substring(0, max) : value;
    }
}
