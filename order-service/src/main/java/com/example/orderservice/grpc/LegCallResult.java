package com.example.orderservice.grpc;

import io.grpc.Status;

/**
 * Outcome of one leg provider call. A business outcome (HELD, CONFLICT, HOLD_EXPIRED, ...) is a {@link Success}
 * carrying the provider response; {@link Failure} means the call itself failed.
 */
public sealed interface LegCallResult<T> {

    record Success<T>(T response) implements LegCallResult<T> {}

    record Failure<T>(LegCallFailure kind, Status.Code code, String description) implements LegCallResult<T> {
        public boolean retryable() {
            return kind == LegCallFailure.RETRYABLE_TRANSPORT;
        }
    }
}
