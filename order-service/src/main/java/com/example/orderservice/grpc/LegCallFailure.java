package com.example.orderservice.grpc;

/**
 * Why a leg provider call failed. Both retryable kinds mean "retry the same step with the same command_id": the
 * provider may already have applied the command, so they are never treated as a leg business failure and never
 * trigger Release/Cancel on their own (design D14).
 */
public enum LegCallFailure {
    /** UNAVAILABLE or DEADLINE_EXCEEDED. */
    RETRYABLE_TRANSPORT,
    /** INTERNAL, UNKNOWN, CANCELLED, ABORTED, RESOURCE_EXHAUSTED, DATA_LOSS, or any code not classified below. */
    UNKNOWN_OUTCOME,
    /** ALREADY_EXISTS / IDEMPOTENCY_CONFLICT: the command_id was reused with different input. */
    IDEMPOTENCY_CONFLICT,
    /**
     * INVALID_ARGUMENT, NOT_FOUND, FAILED_PRECONDITION, PERMISSION_DENIED, UNAUTHENTICATED, UNIMPLEMENTED: the
     * provider rejected the call before acting. Retrying cannot succeed without a fix.
     */
    NON_RETRYABLE;

    public boolean retryable() {
        return this == RETRYABLE_TRANSPORT || this == UNKNOWN_OUTCOME;
    }
}
