package com.example.orderservice.saga;

import com.checkinn.leg.v1.CancelOutcome;
import com.checkinn.leg.v1.CancelResponse;
import com.checkinn.leg.v1.ConfirmResponse;
import com.checkinn.leg.v1.HoldResponse;
import com.checkinn.leg.v1.LegQuote;
import com.checkinn.leg.v1.QuoteOutcome;
import com.checkinn.leg.v1.QuoteResponse;
import com.checkinn.leg.v1.ReleaseResponse;
import com.example.orderservice.allocation.AllocationLedger;
import com.example.orderservice.config.OrderSagaProperties;
import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.CancelInitiator;
import com.example.orderservice.domain.LegFailureCode;
import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderPayment;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.OutboxStatus;
import com.example.orderservice.domain.PaymentState;
import com.example.orderservice.domain.PointsState;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundReason;
import com.example.orderservice.domain.RefundState;
import com.example.orderservice.domain.SagaOutboxEntry;
import com.example.orderservice.domain.SagaStep;
import com.example.orderservice.event.OrderEvents;
import com.example.orderservice.loyalty.LoyaltyGateway;
import com.example.orderservice.refund.RefundRequester;
import com.example.orderservice.repository.OrderLegRepository;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static com.example.orderservice.domain.LegState.CONFIRMED;
import static com.example.orderservice.domain.LegState.CONFIRM_FAILED;
import static com.example.orderservice.domain.LegState.HELD;
import static com.example.orderservice.domain.LegState.HOLD_FAILED;
import static com.example.orderservice.domain.LegState.PENDING;
import static com.example.orderservice.domain.OrderState.AWAITING_PAYMENT;
import static com.example.orderservice.domain.OrderState.COMPENSATING;
import static com.example.orderservice.domain.OrderState.CONFIRMING;
import static com.example.orderservice.domain.OrderState.HOLDING;
import static com.example.orderservice.domain.OrderState.NEEDS_REPLACEMENT;
import static com.example.orderservice.domain.OrderState.PAID;
import static com.example.orderservice.domain.OrderState.PARTIALLY_CONFIRMED;
import static com.example.orderservice.domain.OrderState.REFUNDED;

/**
 * Saga decisions. Every method runs inside the caller's transaction with the order locked ({@link LockedOrder}); the
 * provider commands it implies are only written to the outbox, never sent from here.
 *
 * <p>Design D14: a step whose outcome is unknown is never compensated. A Hold that has not answered is not
 * cancelled and a Confirm that has not answered is not released; the dispatcher retries the same command until it
 * yields a business outcome, which is then handled here against the order's state at that moment.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SagaEngine {

    public enum Applied { APPLIED, INVALID_RESPONSE }

    public static final String GUEST_CANCEL_REFUSED = "GUEST_CANCEL_REFUSED";
    public static final String PROVIDER_CANCELLED_WHILE_CONFIRMING = "PROVIDER_CANCELLED_WHILE_CONFIRMING";
    public static final Set<OrderState> PRE_PAYMENT = EnumSet.of(HOLDING, NEEDS_REPLACEMENT, AWAITING_PAYMENT);
    private static final Set<OrderState> HOLD_PHASE = EnumSet.of(HOLDING, NEEDS_REPLACEMENT);

    private final SagaTransitions transitions;
    private final SagaOutbox outbox;
    private final AllocationLedger ledger;
    private final RefundRequester refunds;
    private final LoyaltyGateway loyalty;
    private final OrderEvents events;
    private final OrderLegRepository legRepository;
    private final OrderSagaProperties properties;
    private final Clock clock;

    // ---------------------------------------------------------------- hold phase

    public void begin(OrderLeg leg) {
        outbox.enqueue(leg, SagaStep.QUOTE, LegRequests.quote(leg));
    }

    /** O4: a new leg row for the failed one, so history stays auditable and command ids never repeat (D3). */
    public OrderLeg replace(LockedOrder locked, OrderLeg failed, JsonNode selection, JsonNode display) {
        Order order = locked.order();
        OrderLeg leg = new OrderLeg();
        leg.setOrderId(order.getId());
        leg.setLegType(failed.getLegType());
        leg.setState(PENDING);
        leg.setRequired(failed.isRequired());
        leg.setReplacesLegId(failed.getId());
        leg.setGeneration(failed.getGeneration() + 1);
        leg.setTripItemId(failed.getTripItemId());
        leg.setProviderItem(selection);
        leg.setDisplay(display);
        LegSchedule.apply(leg);
        legRepository.save(leg);
        locked.addLeg(leg);
        transitions.created(leg, "REPLACED");
        order.setReplacementsUsed(order.getReplacementsUsed() + 1);
        if (locked.currentLegs().stream().noneMatch(l -> l.getState() == HOLD_FAILED)) {
            order.setHoldingDeadline(clock.instant().plus(properties.holdingDeadline()));
            transitions.move(order, HOLDING, "REPLACED");
        }
        begin(leg);
        reconcile(locked);
        return leg;
    }

    /** O5: an optional failed leg leaves the order; the rest is repriced. */
    public void drop(LockedOrder locked, OrderLeg leg) {
        transitions.move(leg, LegState.DROPPED, "DROPPED");
        reconcile(locked);
    }

    /**
     * Expiry or owner cancel before payment: release every hold. A leg whose Hold was never sent fails as
     * ABANDONED; a leg whose Hold may have reached the provider stays pending until it answers (D14).
     */
    public void abandon(LockedOrder locked, OrderState target, String reason) {
        Order order = locked.order();
        transitions.move(order, target, reason);
        for (OrderLeg leg : locked.legs()) {
            if (leg.getState() == HELD) {
                release(leg);
            } else if (leg.getState() == PENDING) {
                abandonUnsent(leg);
            }
        }
        locked.openPayment().ifPresent(payment -> payment.setState(PaymentState.EXPIRED));
        if (order.getPointsState() == PointsState.HELD) {
            order.setPointsState(PointsState.RELEASED);
            loyalty.release(locked);
        }
    }

    private void abandonUnsent(OrderLeg leg) {
        outbox.find(leg, SagaStep.QUOTE).filter(e -> e.getStatus() == OutboxStatus.PENDING).ifPresent(outbox::abandon);
        Optional<SagaOutboxEntry> hold = outbox.find(leg, SagaStep.HOLD);
        hold.filter(SagaEngine::neverSent).filter(e -> e.getStatus() == OutboxStatus.PENDING).ifPresent(outbox::abandon);
        if (hold.isEmpty() || neverSent(hold.get())) holdFailed(leg, LegFailureCode.ABANDONED, "ABANDONED");
    }

    /** Claiming bumps attempts under the order lock before the call, so zero means the command never left. */
    private static boolean neverSent(SagaOutboxEntry entry) {
        return entry.getAttempts() == 0;
    }

    // ---------------------------------------------------------------- payment pivot

    /** The pivot (D3): from here on legs are confirmed or compensated with money, never released for being late. */
    public void paid(LockedOrder locked, OrderPayment payment) {
        Order order = locked.order();
        transitions.move(order, PAID, "PAYMENT_SUCCEEDED");
        order.setPaidAt(payment.getPaidAt());
        ledger.assertBalanced(locked);
        if (order.getPointsState() == PointsState.HELD) {
            order.setPointsState(PointsState.COMMITTED);
            loyalty.commit(locked);
        }
        transitions.move(order, CONFIRMING, "CONFIRM_STARTED");
        for (OrderLeg leg : locked.currentLegs()) {
            if (leg.getState() != HELD) throw new IllegalStateException("Leg " + leg.getId() + " is not held at payment");
            long paidAmount = locked.allocationOf(leg).map(Allocation::getNetAmount)
                    .orElseThrow(() -> new IllegalStateException("Leg " + leg.getId() + " has no allocation"));
            outbox.enqueue(leg, SagaStep.CONFIRM, LegRequests.confirm(SagaOutbox.commandId(leg, SagaStep.CONFIRM), leg, paidAmount));
        }
    }

    // ---------------------------------------------------------------- provider outcomes

    public Applied apply(LockedOrder locked, SagaOutboxEntry entry, Object response) {
        OrderLeg leg = locked.leg(entry.getLegId());
        Applied applied = switch (entry.getStep()) {
            case QUOTE -> onQuote(locked, leg, (QuoteResponse) response);
            case HOLD -> onHold(locked, leg, (HoldResponse) response);
            case CONFIRM -> onConfirm(leg, (ConfirmResponse) response);
            case RELEASE -> onRelease(leg, (ReleaseResponse) response);
            case CANCEL -> onCancel(locked, leg, SagaOutbox.initiator(entry), (CancelResponse) response);
        };
        if (applied == Applied.APPLIED) reconcile(locked);
        return applied;
    }

    private Applied onQuote(LockedOrder locked, OrderLeg leg, QuoteResponse response) {
        if (leg.getState() != PENDING) return Applied.APPLIED;
        if (!HOLD_PHASE.contains(locked.order().getState())) {
            holdFailed(leg, LegFailureCode.ABANDONED, "ABANDONED");
            return Applied.APPLIED;
        }
        if (response.getOutcome() == QuoteOutcome.QUOTE_OUTCOME_NOT_SELLABLE) {
            holdFailed(leg, LegFailureCode.NOT_SELLABLE);
            return Applied.APPLIED;
        }
        if (response.getOutcome() != QuoteOutcome.QUOTE_OUTCOME_QUOTED || !valid(response.getQuote())) return Applied.INVALID_RESPONSE;
        price(leg, response.getQuote());
        outbox.enqueue(leg, SagaStep.HOLD,
                LegRequests.hold(SagaOutbox.commandId(leg, SagaStep.HOLD), locked.order(), leg, response.getQuote()));
        return Applied.APPLIED;
    }

    private Applied onHold(LockedOrder locked, OrderLeg leg, HoldResponse response) {
        if (leg.getState() != PENDING) return Applied.APPLIED;
        switch (response.getOutcome()) {
            case HOLD_OUTCOME_HELD -> {
                Instant expiresAt = instant(response.getExpiresAt());
                if (response.getHoldRef().isBlank() || expiresAt == null) return Applied.INVALID_RESPONSE;
                leg.setHoldRef(response.getHoldRef());
                leg.setHoldExpiresAt(expiresAt);
                if (response.hasCurrentQuote() && valid(response.getCurrentQuote())) price(leg, response.getCurrentQuote());
                transitions.move(leg, HELD, "HOLD_SUCCEEDED");
                // The order was abandoned while this Hold was unanswered: the hold now exists, so undo it.
                if (!HOLD_PHASE.contains(locked.order().getState())) release(leg);
            }
            case HOLD_OUTCOME_CONFLICT -> holdFailed(leg, LegFailureCode.CONFLICT);
            case HOLD_OUTCOME_NOT_SELLABLE -> holdFailed(leg, LegFailureCode.NOT_SELLABLE);
            case HOLD_OUTCOME_PRICE_CHANGED -> {
                if (response.hasCurrentQuote() && valid(response.getCurrentQuote())) price(leg, response.getCurrentQuote());
                holdFailed(leg, LegFailureCode.PRICE_CHANGED);
            }
            default -> {
                return Applied.INVALID_RESPONSE;
            }
        }
        return Applied.APPLIED;
    }

    private Applied onConfirm(OrderLeg leg, ConfirmResponse response) {
        if (leg.getState() != HELD) return Applied.APPLIED;
        switch (response.getOutcome()) {
            case CONFIRM_OUTCOME_CONFIRMED -> {
                if (response.getLegRef().isBlank()) return Applied.INVALID_RESPONSE;
                leg.setLegRef(response.getLegRef());
                transitions.move(leg, CONFIRMED, "CONFIRMED");
            }
            case CONFIRM_OUTCOME_HOLD_EXPIRED -> confirmFailed(leg, LegFailureCode.HOLD_EXPIRED);
            case CONFIRM_OUTCOME_CONFLICT -> confirmFailed(leg, LegFailureCode.CONFLICT);
            default -> {
                return Applied.INVALID_RESPONSE;
            }
        }
        return Applied.APPLIED;
    }

    private Applied onRelease(OrderLeg leg, ReleaseResponse response) {
        if (leg.getState() != HELD) return Applied.APPLIED;
        switch (response.getOutcome()) {
            case RELEASE_OUTCOME_RELEASED -> transitions.move(leg, LegState.RELEASED, "RELEASED");
            case RELEASE_OUTCOME_ALREADY_CONFIRMED -> {
                if (response.getLegRef().isBlank()) return Applied.INVALID_RESPONSE;
                leg.setLegRef(response.getLegRef());
                transitions.move(leg, CONFIRMED, "CONFIRMED");
                cancel(leg, CancelInitiator.COMPENSATION);
            }
            default -> {
                return Applied.INVALID_RESPONSE;
            }
        }
        return Applied.APPLIED;
    }

    private Applied onCancel(LockedOrder locked, OrderLeg leg, CancelInitiator initiator, CancelResponse response) {
        if (leg.getState() != CONFIRMED) return Applied.APPLIED;
        if (response.getOutcome() == CancelOutcome.CANCEL_OUTCOME_NOT_CANCELLABLE) {
            if (initiator == CancelInitiator.COMPENSATION) flagReview(locked, "COMPENSATION_NOT_CANCELLABLE");
            if (initiator == CancelInitiator.GUEST) {
                log.info("[GUEST_CANCEL_REFUSED] order {} leg {}", leg.getOrderId(), leg.getId());
                transitions.note(leg, GUEST_CANCEL_REFUSED);
            }
            return Applied.APPLIED;
        }
        if (response.getOutcome() != CancelOutcome.CANCEL_OUTCOME_CANCELLED || response.getRefundableAmount() < 0) {
            return Applied.INVALID_RESPONSE;
        }
        String reason = initiator == CancelInitiator.GUEST ? "GUEST_CANCELLED" : "COMPENSATION_CANCELLED";
        leg.setCancelInitiator(initiator);
        leg.setCancelReason(reason);
        leg.setProviderRefundableAmount(response.getRefundableAmount());
        transitions.move(leg, LegState.CANCELLED, reason);
        if (locked.settledPayment().isPresent()) {
            locked.allocationOf(leg).ifPresent(allocation -> {
                long amount = initiator == CancelInitiator.GUEST
                        ? Math.min(AllocationLedger.remaining(allocation), response.getRefundableAmount())
                        : AllocationLedger.remaining(allocation);
                refunds.requestLegRefund(locked, allocation, amount,
                        initiator == CancelInitiator.GUEST ? RefundReason.GUEST_CANCEL : RefundReason.COMPENSATION);
            });
        }
        return Applied.APPLIED;
    }

    // ---------------------------------------------------------------- after confirmation

    /**
     * O11/O14: the guest's Cancel for one confirmed leg. Only CONFIRMED legs reach here, so the Hold and Confirm
     * outcomes are known (D14). The refund is decided when the provider answers ({@link #onCancel}).
     */
    public void guestCancel(OrderLeg leg) {
        if (leg.getState() != CONFIRMED) throw new IllegalStateException("Leg " + leg.getId() + " is not confirmed");
        cancel(leg, CancelInitiator.GUEST);
    }

    public boolean cancelInFlight(OrderLeg leg) {
        return outbox.cancelInFlight(leg);
    }

    /** A Confirm that left without a business answer yet: the provider may already hold the leg as confirmed. */
    public boolean confirmOutcomePending(OrderLeg leg) {
        return leg.getState() == HELD && outbox.find(leg, SagaStep.CONFIRM)
                .filter(e -> !neverSent(e))
                .filter(e -> e.getStatus() == OutboxStatus.PENDING || e.getStatus() == OutboxStatus.REVIEW_REQUIRED)
                .isPresent();
    }

    /**
     * D12: the event cannot be applied to a leg that is not CONFIRMED, and the Confirm retry may still confirm it,
     * which would leave a leg the provider has cancelled looking confirmed; only an admin can settle that.
     */
    public void providerCancelledWhileConfirming(LockedOrder locked, OrderLeg leg) {
        flagReview(locked, PROVIDER_CANCELLED_WHILE_CONFIRMING);
        transitions.note(leg, PROVIDER_CANCELLED_WHILE_CONFIRMING);
    }

    /**
     * The provider already cancelled the leg on its side (D12) and refunds it in full, so the guest gets the whole
     * remaining net allocation back. A Cancel of ours still in flight for the leg finds it cancelled and is ignored.
     */
    public Optional<Refund> providerCancelled(LockedOrder locked, OrderLeg leg, String reasonCode) {
        if (leg.getState() != CONFIRMED) throw new IllegalStateException("Leg " + leg.getId() + " is not confirmed");
        leg.setCancelInitiator(CancelInitiator.PROVIDER);
        leg.setCancelReason(reasonCode.length() > 64 ? reasonCode.substring(0, 64) : reasonCode);
        transitions.move(leg, LegState.CANCELLED, "PROVIDER_CANCELLED");
        Optional<Refund> refund = locked.settledPayment().isEmpty() ? Optional.empty()
                : locked.allocationOf(leg).flatMap(allocation -> refunds.requestLegRefund(locked, allocation,
                        AllocationLedger.remaining(allocation), RefundReason.PROVIDER_CANCELLED));
        events.legCancelledByProvider(locked, leg, reasonCode, refund.orElse(null));
        reconcile(locked);
        return refund;
    }

    /** Quote has no provider effect, so giving up on it is safe: the leg fails and the guest can replace or drop it. */
    public void quoteUnavailable(LockedOrder locked, OrderLeg leg) {
        if (leg.getState() != PENDING) return;
        holdFailed(leg, LegFailureCode.PROVIDER_ERROR);
        reconcile(locked);
    }

    /** Keeps the first reason: later retry-limit flags must not hide what an admin has to look at first. */
    public void flagReview(LockedOrder locked, String reason) {
        Order order = locked.order();
        order.setNeedsReview(true);
        if (order.getReviewReason() != null) return;
        order.setReviewReason(reason.length() > 200 ? reason.substring(0, 200) : reason);
    }

    // ---------------------------------------------------------------- order evaluation

    /** Re-derives the order state from its legs and refunds; safe to call any number of times. */
    public void reconcile(LockedOrder locked) {
        switch (locked.order().getState()) {
            case HOLDING, NEEDS_REPLACEMENT -> reconcileHolding(locked);
            case CONFIRMING -> reconcileConfirming(locked);
            case COMPENSATING -> reconcileCompensating(locked);
            case CONFIRMED, PARTIALLY_CONFIRMED -> reconcileSettled(locked);
            default -> {
            }
        }
    }

    private void reconcileHolding(LockedOrder locked) {
        Order order = locked.order();
        List<OrderLeg> current = locked.currentLegs();
        ledger.reprice(locked);
        order.setExpiresAt(current.stream().filter(l -> l.getState() == HELD).map(OrderLeg::getHoldExpiresAt)
                .filter(Objects::nonNull).min(Instant::compareTo).map(min -> min.minus(properties.expiryMargin())).orElse(null));
        if (current.stream().anyMatch(l -> l.getState() == HOLD_FAILED)) {
            if (order.getState() != NEEDS_REPLACEMENT) transitions.move(order, NEEDS_REPLACEMENT, "HOLD_FAILED");
        } else if (!current.isEmpty() && current.stream().allMatch(l -> l.getState() == HELD)) {
            transitions.move(order, AWAITING_PAYMENT, "ALL_HELD");
        } else if (order.getState() == NEEDS_REPLACEMENT) {
            transitions.move(order, HOLDING, "DROPPED");
        }
    }

    private void reconcileConfirming(LockedOrder locked) {
        Order order = locked.order();
        List<OrderLeg> current = locked.currentLegs();
        if (current.stream().anyMatch(l -> l.isRequired() && l.getState() == CONFIRM_FAILED)) {
            compensate(locked, "REQUIRED_CONFIRM_FAILED");
            return;
        }
        if (current.stream().anyMatch(l -> l.getState() == HELD)) return;
        if (current.stream().noneMatch(l -> l.getState() == CONFIRMED)) {
            compensate(locked, "CONFIRM_FAILED");
            return;
        }
        List<OrderLeg> failed = current.stream().filter(l -> l.getState() == CONFIRM_FAILED).toList();
        if (failed.isEmpty()) {
            transitions.move(order, OrderState.CONFIRMED, "ALL_CONFIRMED");
        } else {
            transitions.move(order, PARTIALLY_CONFIRMED, "OPTIONAL_CONFIRM_FAILED");
            failed.forEach(leg -> refundInFull(locked, leg, RefundReason.CONFIRM_FAILED));
        }
        events.orderConfirmed(locked);
    }

    /** A settled order is over once none of its legs can still be used: each is cancelled or failed to confirm. */
    private void reconcileSettled(LockedOrder locked) {
        List<OrderLeg> current = locked.currentLegs();
        if (current.isEmpty() || !current.stream().allMatch(l -> l.getState() == LegState.CANCELLED || l.getState() == CONFIRM_FAILED)) {
            return;
        }
        boolean guest = current.stream().anyMatch(l -> l.getCancelInitiator() == CancelInitiator.GUEST);
        transitions.move(locked.order(), OrderState.CANCELLED, guest ? "GUEST_CANCELLED" : "PROVIDER_CANCELLED");
        locked.order().setCompletedAt(clock.instant());
    }

    private void compensate(LockedOrder locked, String reason) {
        transitions.move(locked.order(), COMPENSATING, reason);
        reconcileCompensating(locked);
    }

    /**
     * Cancels confirmed legs and refunds failed ones. A held leg whose Confirm was never sent is released instead
     * and refunded once released; a leg whose Confirm may have been sent stays HELD until the retry answers, and
     * is then cancelled or refunded on the next pass. REFUNDED needs every refund SUCCEEDED.
     */
    private void reconcileCompensating(LockedOrder locked) {
        Order order = locked.order();
        for (OrderLeg leg : locked.currentLegs()) {
            switch (leg.getState()) {
                case CONFIRMED -> cancel(leg, CancelInitiator.COMPENSATION);
                case CONFIRM_FAILED -> refundInFull(locked, leg, RefundReason.CONFIRM_FAILED);
                case RELEASED -> refundInFull(locked, leg, RefundReason.COMPENSATION);
                case HELD -> outbox.find(leg, SagaStep.CONFIRM)
                        .filter(confirm -> confirm.getStatus() == OutboxStatus.PENDING && neverSent(confirm))
                        .ifPresent(confirm -> {
                            outbox.abandon(confirm);
                            release(leg);
                        });
                default -> {
                }
            }
        }
        boolean legsSettled = locked.currentLegs().stream().noneMatch(l -> l.getState() == HELD || l.getState() == CONFIRMED);
        boolean refundsSettled = locked.refunds().stream().allMatch(r -> r.getState() == RefundState.SUCCEEDED);
        if (legsSettled && refundsSettled) {
            transitions.move(order, REFUNDED, "REFUNDS_COMPLETED");
            order.setCompletedAt(clock.instant());
        }
    }

    // ---------------------------------------------------------------- helpers

    private void release(OrderLeg leg) {
        outbox.enqueue(leg, SagaStep.RELEASE, LegRequests.release(SagaOutbox.commandId(leg, SagaStep.RELEASE), leg));
    }

    private void cancel(OrderLeg leg, CancelInitiator initiator) {
        outbox.enqueueCancel(leg, initiator, commandId -> LegRequests.cancel(commandId, leg, initiator));
    }

    private void refundInFull(LockedOrder locked, OrderLeg leg, RefundReason reason) {
        locked.allocationOf(leg).ifPresent(allocation ->
                refunds.requestLegRefund(locked, allocation, AllocationLedger.remaining(allocation), reason));
    }

    private void holdFailed(OrderLeg leg, LegFailureCode code) {
        holdFailed(leg, code, "HOLD_FAILED");
    }

    private void holdFailed(OrderLeg leg, LegFailureCode code, String reason) {
        leg.setFailureCode(code);
        transitions.move(leg, HOLD_FAILED, reason);
    }

    private void confirmFailed(OrderLeg leg, LegFailureCode code) {
        leg.setFailureCode(code);
        transitions.move(leg, CONFIRM_FAILED, "CONFIRM_FAILED");
    }

    private static boolean valid(LegQuote quote) {
        return quote.getTotalPrice() >= 0 && quote.getUnitPrice() >= 0
                && (quote.getCurrency().isEmpty() || "VND".equals(quote.getCurrency()));
    }

    private static void price(OrderLeg leg, LegQuote quote) {
        leg.setUnitPrice(quote.getUnitPrice());
        leg.setTotalPrice(quote.getTotalPrice());
        leg.setCurrency("VND");
        leg.setPolicyCode(quote.getPolicyCode().isBlank() ? null : quote.getPolicyCode());
        leg.setPolicyVersion(quote.getPolicyCode().isBlank() ? null : quote.getPolicyVersion());
        leg.setQuoteExpiresAt(instant(quote.getQuoteExpiresAt()));
    }

    static Instant instant(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
