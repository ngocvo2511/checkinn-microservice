package com.example.orderservice.grpc;

public enum LegCallFailure {
    /** UNAVAILABLE or DEADLINE_EXCEEDED: the provider may or may not have acted; retry with the same command ID. */
    RETRYABLE_TRANSPORT,
    /** The command ID was reused with different input. Retrying cannot succeed. */
    IDEMPOTENCY_CONFLICT,
    /** Any other gRPC error (auth, invalid argument, internal). Retrying cannot succeed without a fix. */
    NON_RETRYABLE
}
