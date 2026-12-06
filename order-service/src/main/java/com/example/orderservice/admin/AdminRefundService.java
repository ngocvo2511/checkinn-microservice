package com.example.orderservice.admin;

import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.ManualRefundRequest;
import com.example.orderservice.domain.ManualRefundState;
import com.example.orderservice.domain.OrderPayment;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundOutcome;
import com.example.orderservice.domain.RefundState;
import com.example.orderservice.repository.ManualRefundRequestRepository;
import com.example.orderservice.repository.RefundRepository;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.saga.OrderLocks;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.web.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A2/A3: an admin records the outcome of a manual refund. The decision only changes the queue row, which is what
 * ManualRefundProvider.query answers from; the refund itself moves when the pipeline next queries it, so the refund,
 * ledger and email are applied in one place. The refund is made due now so that happens on the next pipeline run,
 * unless a pipeline call holds its lease: that call's answer is applied first and the next query picks the decision up.
 */
@Service
@RequiredArgsConstructor
public class AdminRefundService {

    public static final String ALREADY_DECIDED = "REFUND_ALREADY_DECIDED";

    private final ManualRefundRequestRepository requests;
    private final RefundRepository refunds;
    private final OrderLocks locks;
    private final Clock clock;

    @Transactional
    public AdminViews.AdminRefundItem succeed(UUID requestId, String externalRef, CurrentUser admin) {
        String ref = required("externalRef", externalRef, 200);
        return decide(requestId, request -> {
            if (request.getState() == ManualRefundState.SUCCEEDED && ref.equals(request.getExternalRef())) return false;
            if (request.getState() != ManualRefundState.PENDING) throw alreadyDecided();
            request.setState(ManualRefundState.SUCCEEDED);
            request.setExternalRef(ref);
            return true;
        }, admin);
    }

    @Transactional
    public AdminViews.AdminRefundItem fail(UUID requestId, String reason, CurrentUser admin) {
        String failure = required("reason", reason, 500);
        return decide(requestId, request -> {
            if (request.getState() == ManualRefundState.FAILED && failure.equals(request.getFailureReason())) return false;
            if (request.getState() != ManualRefundState.PENDING) throw alreadyDecided();
            request.setState(ManualRefundState.FAILED);
            request.setFailureReason(failure);
            return true;
        }, admin);
    }

    private interface Decision {
        /** @return false for a replay of the decision already recorded */
        boolean apply(ManualRefundRequest request);
    }

    private AdminViews.AdminRefundItem decide(UUID requestId, Decision decision, CurrentUser admin) {
        UUID orderId = requests.findOrderIdById(requestId).orElseThrow(ApiException::notFound);
        LockedOrder locked = locks.lock(orderId).orElseThrow(ApiException::notFound);
        // Payment, allocation and refund rows are locked before the queue row, keeping the design D5 lock order.
        locked.refunds();
        ManualRefundRequest request = requests.findByIdForUpdate(requestId).orElseThrow(ApiException::notFound);
        Refund refund = locked.refunds().stream().filter(r -> r.getId().equals(request.getRefundId())).findFirst()
                .orElseThrow(() -> new IllegalStateException("Manual refund " + requestId + " has no refund"));
        if (decision.apply(request)) {
            Instant now = clock.instant();
            request.setDecidedBy(admin.id());
            request.setDecidedAt(now);
            requests.save(request);
            boolean leased = refund.getLeaseUntil() != null && refund.getLeaseUntil().isAfter(now);
            if (!leased && refund.getExecutionNo() == request.getExecutionNo() && refund.getLastOutcome() == RefundOutcome.UNKNOWN
                    && (refund.getState() == RefundState.REQUESTED || refund.getState() == RefundState.REVIEW_REQUIRED)) {
                refund.setNextAttemptAt(now);
                refunds.save(refund);
            }
        }
        OrderPayment payment = locked.payments().stream().filter(p -> p.getId().equals(refund.getPaymentId())).findFirst()
                .orElseThrow(() -> new IllegalStateException("Refund " + refund.getId() + " has no payment"));
        Allocation allocation = refund.getAllocationId() == null ? null : locked.allocations().stream()
                .filter(a -> Objects.equals(a.getId(), refund.getAllocationId())).findFirst().orElse(null);
        return OrderAdminQueryService.item(request, refund, locked.order(), payment, allocation);
    }

    private static String required(String field, String value, int max) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.isEmpty() || trimmed.length() > max) throw ApiException.invalid(field, "must be 1.." + max + " characters");
        return trimmed;
    }

    private static ApiException alreadyDecided() {
        return ApiException.conflict(ALREADY_DECIDED, "This refund has already been decided");
    }
}
