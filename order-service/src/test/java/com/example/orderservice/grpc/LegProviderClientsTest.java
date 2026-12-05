package com.example.orderservice.grpc;

import com.checkinn.leg.v1.CancelRequest;
import com.checkinn.leg.v1.CancelResponse;
import com.checkinn.leg.v1.ConfirmOutcome;
import com.checkinn.leg.v1.ConfirmRequest;
import com.checkinn.leg.v1.ConfirmResponse;
import com.checkinn.leg.v1.HoldOutcome;
import com.checkinn.leg.v1.HoldRequest;
import com.checkinn.leg.v1.HoldResponse;
import com.checkinn.leg.v1.LegProviderGrpc;
import com.checkinn.leg.v1.QuoteRequest;
import com.checkinn.leg.v1.ReleaseRequest;
import com.example.orderservice.domain.LegType;
import com.example.orderservice.security.OrderServiceTokenProvider;
import io.grpc.Channel;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import com.nimbusds.jwt.SignedJWT;
import io.grpc.ServerInterceptor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LegProviderClientsTest {

    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    /** Fails each call with the status configured for its command ID, or answers a fixed business outcome. */
    static final class FakeProvider extends LegProviderGrpc.LegProviderImplBase {
        final Map<String, Status> failures = new ConcurrentHashMap<>();
        volatile long delayMillis;

        private boolean fail(String commandId, StreamObserver<?> observer) {
            Status status = failures.get(commandId);
            if (status == null) return false;
            observer.onError(status.asRuntimeException());
            return true;
        }

        @Override
        public void hold(HoldRequest request, StreamObserver<HoldResponse> observer) {
            if (fail(request.getCommandId(), observer)) return;
            observer.onNext(HoldResponse.newBuilder().setOutcome(HoldOutcome.HOLD_OUTCOME_CONFLICT).build());
            observer.onCompleted();
        }

        @Override
        public void confirm(ConfirmRequest request, StreamObserver<ConfirmResponse> observer) {
            if (delayMillis > 0) {
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            observer.onNext(ConfirmResponse.newBuilder().setOutcome(ConfirmOutcome.CONFIRM_OUTCOME_CONFIRMED).setLegRef("ref").build());
            observer.onCompleted();
        }

        @Override
        public void cancel(CancelRequest request, StreamObserver<CancelResponse> observer) {
            fail(request.getCommandId(), observer);
        }
    }

    private final Map<LegType, FakeProvider> providers = new EnumMap<>(LegType.class);
    private final Map<LegType, String> seenAuthorization = new ConcurrentHashMap<>();
    private final Map<LegType, Server> servers = new EnumMap<>(LegType.class);
    private final Map<LegType, ManagedChannel> channels = new EnumMap<>(LegType.class);
    private LegProviderClients clients;

    @BeforeEach
    void start() throws Exception {
        for (LegType type : LegType.values()) {
            FakeProvider provider = new FakeProvider();
            String name = "leg-" + type + "-" + System.nanoTime();
            ServerInterceptor capture = new ServerInterceptor() {
                @Override
                public <Q, R> io.grpc.ServerCall.Listener<Q> interceptCall(io.grpc.ServerCall<Q, R> call, Metadata headers,
                                                                          io.grpc.ServerCallHandler<Q, R> next) {
                    seenAuthorization.put(type, headers.get(AUTHORIZATION));
                    return next.startCall(call, headers);
                }
            };
            servers.put(type, InProcessServerBuilder.forName(name).directExecutor()
                    .addService(ServerInterceptors.intercept(provider, capture)).build().start());
            channels.put(type, InProcessChannelBuilder.forName(name).build());
            providers.put(type, provider);
        }
        Map<LegType, Channel> asChannels = new EnumMap<>(channels);
        clients = new LegProviderClients(asChannels,
                new OrderServiceTokenProvider("unit-only-order-signing-key-not-production-0123456789", Clock.systemUTC()),
                Duration.ofMillis(300));
    }

    @AfterEach
    void stop() throws Exception {
        for (ManagedChannel channel : channels.values()) channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        for (Server server : servers.values()) server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
    }

    private static HoldRequest hold(String commandId) {
        return HoldRequest.newBuilder().setCommandId(commandId).build();
    }

    @Test
    void businessOutcomesAreSuccessfulCalls() {
        LegCallResult<HoldResponse> result = clients.hold(LegType.BUS, hold("c1"));
        assertThat(result).isInstanceOf(LegCallResult.Success.class);
        assertThat(((LegCallResult.Success<HoldResponse>) result).response().getOutcome()).isEqualTo(HoldOutcome.HOLD_OUTCOME_CONFLICT);
    }

    @Test
    void eachLegTypeReachesItsProviderWithATokenForThatAudience() throws Exception {
        for (LegType type : LegType.values()) {
            clients.hold(type, hold("c-" + type));
            String header = seenAuthorization.get(type);
            assertThat(header).startsWith("Bearer ");
            assertThat(SignedJWT.parse(header.substring(7)).getJWTClaimsSet().getAudience())
                    .containsExactly(LegProviderClients.serviceName(type));
        }
        assertThat(LegProviderClients.serviceName(LegType.HOTEL)).isEqualTo("booking-service");
        assertThat(LegProviderClients.serviceName(LegType.BUS)).isEqualTo("transport-service");
        assertThat(LegProviderClients.serviceName(LegType.TOUR)).isEqualTo("tour-service");
    }

    @Test
    void unavailableIsARetryableTransportFailure() {
        providers.get(LegType.HOTEL).failures.put("c2", Status.UNAVAILABLE.withDescription("down"));
        var failure = (LegCallResult.Failure<HoldResponse>) clients.hold(LegType.HOTEL, hold("c2"));
        assertThat(failure.kind()).isEqualTo(LegCallFailure.RETRYABLE_TRANSPORT);
        assertThat(failure.retryable()).isTrue();
        assertThat(failure.code()).isEqualTo(Status.Code.UNAVAILABLE);
    }

    @Test
    void deadlineIsEnforcedPerCallAndRetryable() {
        providers.get(LegType.TOUR).delayMillis = 1_000;
        var failure = (LegCallResult.Failure<ConfirmResponse>) clients.confirm(LegType.TOUR,
                ConfirmRequest.newBuilder().setCommandId("c3").build());
        assertThat(failure.code()).isEqualTo(Status.Code.DEADLINE_EXCEEDED);
        assertThat(failure.kind()).isEqualTo(LegCallFailure.RETRYABLE_TRANSPORT);
    }

    @Test
    void idempotencyConflictIsNotRetryable() {
        providers.get(LegType.BUS).failures.put("c4", Status.ALREADY_EXISTS.withDescription("IDEMPOTENCY_CONFLICT"));
        var failure = (LegCallResult.Failure<HoldResponse>) clients.hold(LegType.BUS, hold("c4"));
        assertThat(failure.kind()).isEqualTo(LegCallFailure.IDEMPOTENCY_CONFLICT);
        assertThat(failure.retryable()).isFalse();
    }

    @Test
    void errorsThatMayFollowAnAppliedCommandAreUnknownOutcomesAndRetryable() {
        Status[] unknown = {Status.INTERNAL, Status.UNKNOWN, Status.CANCELLED, Status.ABORTED, Status.RESOURCE_EXHAUSTED,
                Status.DATA_LOSS, Status.ALREADY_EXISTS.withDescription("something else")};
        for (int i = 0; i < unknown.length; i++) {
            providers.get(LegType.HOTEL).failures.put("u" + i, unknown[i]);
            var failure = (LegCallResult.Failure<CancelResponse>) clients.cancel(LegType.HOTEL,
                    CancelRequest.newBuilder().setCommandId("u" + i).build());
            assertThat(failure.kind()).as(unknown[i].getCode().name()).isEqualTo(LegCallFailure.UNKNOWN_OUTCOME);
            assertThat(failure.retryable()).isTrue();
        }
    }

    @Test
    void rejectionsBeforeTheProviderActsAreNotRetryable() {
        Status[] rejected = {Status.INVALID_ARGUMENT, Status.NOT_FOUND, Status.FAILED_PRECONDITION, Status.PERMISSION_DENIED,
                Status.UNAUTHENTICATED, Status.UNIMPLEMENTED};
        for (int i = 0; i < rejected.length; i++) {
            providers.get(LegType.BUS).failures.put("r" + i, rejected[i]);
            var failure = (LegCallResult.Failure<CancelResponse>) clients.cancel(LegType.BUS,
                    CancelRequest.newBuilder().setCommandId("r" + i).build());
            assertThat(failure.kind()).as(rejected[i].getCode().name()).isEqualTo(LegCallFailure.NON_RETRYABLE);
            assertThat(failure.retryable()).isFalse();
        }
    }

    @Test
    void unimplementedOperationIsNotRetryable() {
        var failure = (LegCallResult.Failure<?>) clients.quote(LegType.HOTEL, QuoteRequest.getDefaultInstance());
        assertThat(failure.code()).isEqualTo(Status.Code.UNIMPLEMENTED);
        assertThat(failure.kind()).isEqualTo(LegCallFailure.NON_RETRYABLE);
        assertThat(clients.release(LegType.HOTEL, ReleaseRequest.getDefaultInstance()))
                .isInstanceOf(LegCallResult.Failure.class);
    }

    @Test
    void everyLegTypeNeedsAChannel() {
        assertThatThrownBy(() -> new LegProviderClients(Map.of(LegType.BUS, channels.get(LegType.BUS)),
                new OrderServiceTokenProvider("unit-only-order-signing-key-not-production-0123456789", Clock.systemUTC()),
                Duration.ofSeconds(5))).isInstanceOf(IllegalArgumentException.class);
    }
}
