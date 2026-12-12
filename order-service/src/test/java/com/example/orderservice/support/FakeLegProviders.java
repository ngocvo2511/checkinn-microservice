package com.example.orderservice.support;

import com.checkinn.leg.v1.CancelOutcome;
import com.checkinn.leg.v1.CancelRequest;
import com.checkinn.leg.v1.CancelResponse;
import com.checkinn.leg.v1.ConfirmOutcome;
import com.checkinn.leg.v1.ConfirmRequest;
import com.checkinn.leg.v1.ConfirmResponse;
import com.checkinn.leg.v1.HoldOutcome;
import com.checkinn.leg.v1.HoldRequest;
import com.checkinn.leg.v1.HoldResponse;
import com.checkinn.leg.v1.LegQuote;
import com.checkinn.leg.v1.QuoteOutcome;
import com.checkinn.leg.v1.QuoteRequest;
import com.checkinn.leg.v1.QuoteResponse;
import com.checkinn.leg.v1.ReleaseOutcome;
import com.checkinn.leg.v1.ReleaseRequest;
import com.checkinn.leg.v1.ReleaseResponse;
import com.example.orderservice.domain.LegType;
import com.example.orderservice.domain.SagaStep;
import com.example.orderservice.grpc.LegCallFailure;
import com.example.orderservice.grpc.LegCallResult;
import com.example.orderservice.grpc.LegProviderClients;
import io.grpc.Channel;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Scriptable leg providers. Each (type, step) has a queue of answers: a response message, or a {@link LegCallFailure}
 * to fail the call. An empty queue answers the happy path. Like real providers, effects are keyed by command id, so
 * a retried command applies at most once ({@link #effects}).
 */
public class FakeLegProviders extends LegProviderClients {

    public record Call(LegType type, SagaStep step, String commandId, String ref) {}

    public final List<Call> calls = Collections.synchronizedList(new ArrayList<>());
    public final Set<String> effects = Collections.synchronizedSet(new HashSet<>());
    public final Map<LegType, Long> prices = new EnumMap<>(Map.of(LegType.HOTEL, 3_000_000L, LegType.BUS, 1_200_000L,
            LegType.TOUR, 800_000L));
    /** The policies the real providers capture today. */
    public static final Map<LegType, String> POLICIES = Map.of(LegType.HOTEL, "STANDARD_24H_V1", LegType.BUS, "BUS_STANDARD",
            LegType.TOUR, "TOUR_FLEX");
    private final Map<String, Deque<Object>> script = new ConcurrentHashMap<>();
    private final Clock clock;
    public Duration holdTtl = Duration.ofMinutes(15);

    public FakeLegProviders(Clock clock) {
        super(channels(), null, Duration.ofSeconds(5), com.example.orderservice.resilience.CircuitBreakers.disabled());
        this.clock = clock;
    }

    private static Map<LegType, Channel> channels() {
        Map<LegType, Channel> channels = new EnumMap<>(LegType.class);
        for (LegType type : LegType.values()) channels.put(type, InProcessChannelBuilder.forName("unused-" + type).build());
        return channels;
    }

    public FakeLegProviders then(LegType type, SagaStep step, Object... answers) {
        Deque<Object> queue = script.computeIfAbsent(type + ":" + step, k -> new ArrayDeque<>());
        Collections.addAll(queue, answers);
        return this;
    }

    public List<Call> calls(LegType type, SagaStep step) {
        synchronized (calls) {
            return calls.stream().filter(c -> c.type() == type && c.step() == step).toList();
        }
    }

    public List<Call> calls(SagaStep step) {
        synchronized (calls) {
            return calls.stream().filter(c -> c.step() == step).toList();
        }
    }

    @SuppressWarnings("unchecked")
    private <R> LegCallResult<R> answer(LegType type, SagaStep step, String commandId, String ref, R happy) {
        calls.add(new Call(type, step, commandId, ref));
        Deque<Object> queue = script.get(type + ":" + step);
        Object next = queue == null ? null : queue.poll();
        if (next instanceof LegCallFailure failure) {
            // An unknown outcome may still have been applied by the provider.
            if (failure == LegCallFailure.UNKNOWN_OUTCOME && commandId != null) effects.add(step + ":" + commandId);
            Status.Code code = switch (failure) {
                case RETRYABLE_TRANSPORT -> Status.Code.UNAVAILABLE;
                case UNKNOWN_OUTCOME -> Status.Code.INTERNAL;
                case IDEMPOTENCY_CONFLICT -> Status.Code.ALREADY_EXISTS;
                case NON_RETRYABLE -> Status.Code.INVALID_ARGUMENT;
            };
            return new LegCallResult.Failure<>(failure, code, failure.name());
        }
        if (commandId != null) effects.add(step + ":" + commandId);
        return new LegCallResult.Success<>(next == null ? happy : (R) next);
    }

    public LegQuote quote(LegType type) {
        long price = prices.get(type);
        return LegQuote.newBuilder().setUnitPrice(price).setTotalPrice(price).setCurrency("VND")
                .setPolicyCode(POLICIES.get(type)).setPolicyVersion(1).build();
    }

    @Override
    public LegCallResult<QuoteResponse> quote(LegType type, QuoteRequest request) {
        return answer(type, SagaStep.QUOTE, null, null,
                QuoteResponse.newBuilder().setOutcome(QuoteOutcome.QUOTE_OUTCOME_QUOTED).setQuote(quote(type)).build());
    }

    @Override
    public LegCallResult<HoldResponse> hold(LegType type, HoldRequest request) {
        return answer(type, SagaStep.HOLD, request.getCommandId(), request.getOrderLegId(), HoldResponse.newBuilder()
                .setOutcome(HoldOutcome.HOLD_OUTCOME_HELD).setHoldRef("hold-" + request.getOrderLegId())
                .setExpiresAt(clock.instant().plus(holdTtl).toString()).build());
    }

    @Override
    public LegCallResult<ConfirmResponse> confirm(LegType type, ConfirmRequest request) {
        return answer(type, SagaStep.CONFIRM, request.getCommandId(), request.getHoldRef(), ConfirmResponse.newBuilder()
                .setOutcome(ConfirmOutcome.CONFIRM_OUTCOME_CONFIRMED).setLegRef("ref-" + request.getHoldRef()).build());
    }

    @Override
    public LegCallResult<ReleaseResponse> release(LegType type, ReleaseRequest request) {
        return answer(type, SagaStep.RELEASE, request.getCommandId(), request.getHoldRef(),
                ReleaseResponse.newBuilder().setOutcome(ReleaseOutcome.RELEASE_OUTCOME_RELEASED).build());
    }

    @Override
    public LegCallResult<CancelResponse> cancel(LegType type, CancelRequest request) {
        return answer(type, SagaStep.CANCEL, request.getCommandId(), request.getLegRef(), CancelResponse.newBuilder()
                .setOutcome(CancelOutcome.CANCEL_OUTCOME_CANCELLED).setRefundableAmount(prices.get(type)).build());
    }

    public static HoldResponse holdOutcome(HoldOutcome outcome) {
        return HoldResponse.newBuilder().setOutcome(outcome).build();
    }

    public static ConfirmResponse confirmOutcome(ConfirmOutcome outcome) {
        return ConfirmResponse.newBuilder().setOutcome(outcome).build();
    }
}
