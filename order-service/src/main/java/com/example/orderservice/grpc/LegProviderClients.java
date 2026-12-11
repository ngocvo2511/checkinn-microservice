package com.example.orderservice.grpc;

import com.example.orderservice.resilience.CircuitBreakers;
import com.checkinn.leg.v1.CancelRequest;
import com.checkinn.leg.v1.CancelResponse;
import com.checkinn.leg.v1.ConfirmRequest;
import com.checkinn.leg.v1.ConfirmResponse;
import com.checkinn.leg.v1.HoldRequest;
import com.checkinn.leg.v1.HoldResponse;
import com.checkinn.leg.v1.LegProviderGrpc;
import com.checkinn.leg.v1.LegProviderGrpc.LegProviderBlockingStub;
import com.checkinn.leg.v1.QuoteRequest;
import com.checkinn.leg.v1.QuoteResponse;
import com.checkinn.leg.v1.ReleaseRequest;
import com.checkinn.leg.v1.ReleaseResponse;
import com.example.orderservice.domain.LegType;
import com.example.orderservice.security.OrderServiceTokenProvider;
import io.grpc.Channel;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;

/** Calls the LegProvider of the vertical that sells a leg type. Holds no saga state. */
public class LegProviderClients {

    public static final String IDEMPOTENCY_CONFLICT = "IDEMPOTENCY_CONFLICT";
    public static final String CIRCUIT_OPEN = "CIRCUIT_OPEN";
    public static final String INVENTORY_BUSY = "INVENTORY_BUSY";
    private static final java.util.Set<Status.Code> OUTAGE_CODES = java.util.EnumSet.of(
            Status.Code.UNAVAILABLE, Status.Code.DEADLINE_EXCEEDED, Status.Code.INTERNAL, Status.Code.UNKNOWN);
    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final Map<LegType, Channel> channels;
    private final OrderServiceTokenProvider tokens;
    private final Duration deadline;
    private final CircuitBreakers breakers;

    public LegProviderClients(Map<LegType, Channel> channels, OrderServiceTokenProvider tokens, Duration deadline,
                              CircuitBreakers breakers) {
        for (LegType type : LegType.values()) {
            if (!channels.containsKey(type)) throw new IllegalArgumentException("No leg provider channel for " + type);
        }
        this.channels = new EnumMap<>(channels);
        this.tokens = tokens;
        this.deadline = deadline;
        this.breakers = breakers;
    }

    /** gRPC client name and service JWT audience: the provider's spring.application.name. */
    public static String serviceName(LegType type) {
        return switch (type) {
            case HOTEL -> "booking-service";
            case BUS -> "transport-service";
            case TOUR -> "tour-service";
        };
    }

    public LegCallResult<QuoteResponse> quote(LegType type, QuoteRequest request) {
        return call(type, request, LegProviderBlockingStub::quote);
    }

    public LegCallResult<HoldResponse> hold(LegType type, HoldRequest request) {
        return call(type, request, LegProviderBlockingStub::hold);
    }

    public LegCallResult<ConfirmResponse> confirm(LegType type, ConfirmRequest request) {
        return call(type, request, LegProviderBlockingStub::confirm);
    }

    public LegCallResult<ReleaseResponse> release(LegType type, ReleaseRequest request) {
        return call(type, request, LegProviderBlockingStub::release);
    }

    public LegCallResult<CancelResponse> cancel(LegType type, CancelRequest request) {
        return call(type, request, LegProviderBlockingStub::cancel);
    }

    public static String breakerName(LegType type) {
        return "leg-" + type.name().toLowerCase(java.util.Locale.ROOT);
    }

    private <Q, R> LegCallResult<R> call(LegType type, Q request, BiFunction<LegProviderBlockingStub, Q, R> method) {
        return breakers.call(breakerName(type), () -> send(type, request, method), LegProviderClients::providerFailed,
                unexpected -> false,
                () -> new LegCallResult.Failure<>(LegCallFailure.RETRYABLE_TRANSPORT, Status.Code.UNAVAILABLE, CIRCUIT_OPEN));
    }

    /** INVENTORY_BUSY is the provider shedding load on one room type, not a provider outage. */
    static boolean providerFailed(LegCallResult<?> result) {
        return result instanceof LegCallResult.Failure<?> failure
                && OUTAGE_CODES.contains(failure.code())
                && !INVENTORY_BUSY.equals(failure.description());
    }

    private <Q, R> LegCallResult<R> send(LegType type, Q request, BiFunction<LegProviderBlockingStub, Q, R> method) {
        Metadata headers = new Metadata();
        headers.put(AUTHORIZATION, tokens.tokenFor(serviceName(type)));
        LegProviderBlockingStub stub = LegProviderGrpc.newBlockingStub(channels.get(type))
                .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
                .withDeadlineAfter(deadline.toMillis(), TimeUnit.MILLISECONDS);
        try {
            return new LegCallResult.Success<>(method.apply(stub, request));
        } catch (StatusRuntimeException failed) {
            return failure(failed.getStatus());
        }
    }

    static <R> LegCallResult<R> failure(Status status) {
        LegCallFailure kind = switch (status.getCode()) {
            case UNAVAILABLE, DEADLINE_EXCEEDED -> LegCallFailure.RETRYABLE_TRANSPORT;
            case INVALID_ARGUMENT, NOT_FOUND, FAILED_PRECONDITION, PERMISSION_DENIED, UNAUTHENTICATED, UNIMPLEMENTED ->
                    LegCallFailure.NON_RETRYABLE;
            case ALREADY_EXISTS -> IDEMPOTENCY_CONFLICT.equals(status.getDescription())
                    ? LegCallFailure.IDEMPOTENCY_CONFLICT : LegCallFailure.UNKNOWN_OUTCOME;
            // Anything else may have been applied by the provider before failing.
            default -> LegCallFailure.UNKNOWN_OUTCOME;
        };
        return new LegCallResult.Failure<>(kind, status.getCode(), status.getDescription());
    }
}
