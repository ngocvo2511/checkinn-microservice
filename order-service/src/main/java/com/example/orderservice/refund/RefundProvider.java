package com.example.orderservice.refund;

import com.example.orderservice.domain.RefundOutcome;
import com.example.orderservice.domain.RefundReason;

import java.util.UUID;

/**
 * Moves refund money back to the payer (design D10). Both calls are keyed by {@link Command#providerCommandId()}:
 * an execute repeated with the same id must not refund twice, and after an UNKNOWN answer the pipeline only queries.
 * Calls run outside any database transaction and must not touch order rows.
 */
public interface RefundProvider {

    Result execute(Command command);

    Result query(Command command);

    record Command(UUID providerCommandId, UUID refundId, int executionNo, UUID orderId, UUID paymentId, long amount,
                   RefundReason reason) {}

    /**
     * {@code retryable} only matters for FAILURE: false means the provider has decided for good (for example an admin
     * rejected a manual refund), so the refund goes FAILED without another execute. {@code awaitingDecision} marks an
     * UNKNOWN that is a known waiting state (a manual refund nobody has decided yet): it is queried again but never
     * counts toward the attempt limit.
     */
    record Result(RefundOutcome outcome, String externalRef, String reason, boolean retryable, boolean awaitingDecision) {

        public static Result success(String externalRef) {
            return new Result(RefundOutcome.SUCCESS, externalRef, null, false, false);
        }

        public static Result failure(String reason, boolean retryable) {
            return new Result(RefundOutcome.FAILURE, null, reason, retryable, false);
        }

        public static Result unknown(String reason) {
            return new Result(RefundOutcome.UNKNOWN, null, reason, true, false);
        }

        public static Result pending() {
            return new Result(RefundOutcome.UNKNOWN, null, null, true, true);
        }
    }
}
