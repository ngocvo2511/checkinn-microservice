package com.example.orderservice.saga;

import com.checkinn.leg.v1.CancelRequest;
import com.checkinn.leg.v1.CancelResponse;
import com.checkinn.leg.v1.ConfirmRequest;
import com.checkinn.leg.v1.ConfirmResponse;
import com.checkinn.leg.v1.HoldRequest;
import com.checkinn.leg.v1.HoldResponse;
import com.checkinn.leg.v1.QuoteRequest;
import com.checkinn.leg.v1.QuoteResponse;
import com.checkinn.leg.v1.ReleaseRequest;
import com.checkinn.leg.v1.ReleaseResponse;
import com.example.orderservice.config.OrderSagaProperties;
import com.example.orderservice.domain.LegType;
import com.example.orderservice.domain.OutboxStatus;
import com.example.orderservice.domain.SagaOutboxEntry;
import com.example.orderservice.domain.SagaStep;
import com.example.orderservice.grpc.LegCallFailure;
import com.example.orderservice.grpc.LegCallResult;
import com.example.orderservice.grpc.LegProviderClients;
import com.example.orderservice.repository.SagaOutboxRepository;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.ProtocolMessageEnum;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Sends due saga_outbox commands to the leg providers and records typed outcomes.
 *
 * <p>Claiming takes a per-row lease under the order lock (attempts + 1, next_attempt_at = now + lease) and commits,
 * so the provider call never runs inside a database transaction. The outcome is written in a second transaction
 * that locks the order again and only applies it if the row is still PENDING with the claimed attempt number; a
 * dispatcher whose lease ran out (crash, slow call) is simply ignored. Rows whose lease expired are claimed again,
 * which is also how work resumes after a restart. Every resend uses the stored request bytes and command id.
 *
 * <p>Design D14: an effectful command whose outcome is unknown is retried for as long as it takes. Past
 * maxAttempts the order is flagged for review but the command keeps retrying at the longest backoff; only a
 * rejected command (non-retryable, idempotency conflict) or an outcome the engine could not apply stops at
 * REVIEW_REQUIRED, from where an admin can re-drive it under the same command id.
 */
@Slf4j
@Component
public class SagaDispatcher {

    private record Claim(UUID entryId, int attempt, SagaStep step, LegType legType, byte[] request) {}

    private final SagaOutboxRepository entries;
    private final OrderLocks locks;
    private final SagaEngine engine;
    private final LegProviderClients providers;
    private final TransactionTemplate transactions;
    private final OrderSagaProperties properties;
    private final Clock clock;

    public SagaDispatcher(SagaOutboxRepository entries, OrderLocks locks, SagaEngine engine, LegProviderClients providers,
                          PlatformTransactionManager transactionManager, OrderSagaProperties properties, Clock clock) {
        this.entries = entries;
        this.locks = locks;
        this.engine = engine;
        this.providers = providers;
        this.transactions = new TransactionTemplate(transactionManager);
        this.properties = properties;
        this.clock = clock;
    }

    /** @return the number of commands sent */
    public int dispatchDue() {
        List<UUID> due = entries.findDueIds(OutboxStatus.PENDING, clock.instant(), PageRequest.of(0, properties.batchSize()));
        int sent = 0;
        for (UUID id : due) {
            try {
                if (dispatch(id)) sent++;
            } catch (RuntimeException failed) {
                log.error("[SAGA_DISPATCH_FAILED] entry {}: {}", id, failed.getClass().getSimpleName(), failed);
            }
        }
        return sent;
    }

    public boolean dispatch(UUID entryId) {
        Claim claim = transactions.execute(status -> claim(entryId));
        if (claim == null) return false;
        LegCallResult<?> result = call(claim);
        try {
            transactions.executeWithoutResult(status -> complete(claim, result));
        } catch (RuntimeException applyFailed) {
            // The outcome transaction rolled back; park the command instead of re-sending it forever unnoticed.
            log.error("[SAGA_APPLY_FAILED] entry {}: {}", claim.entryId(), applyFailed.getClass().getSimpleName(), applyFailed);
            transactions.executeWithoutResult(status -> parkAfterApplyFailure(claim, applyFailed));
        }
        return true;
    }

    private void parkAfterApplyFailure(Claim claim, RuntimeException failure) {
        UUID orderId = entries.findOrderIdById(claim.entryId()).orElseThrow();
        LockedOrder locked = locks.require(orderId);
        SagaOutboxEntry entry = entries.findById(claim.entryId()).orElseThrow();
        if (entry.getStatus() != OutboxStatus.PENDING || entry.getAttempts() != claim.attempt()) return;
        entry.setLastError(truncate("APPLY_FAILED " + failure.getClass().getSimpleName()));
        entry.setStatus(OutboxStatus.REVIEW_REQUIRED);
        entries.save(entry);
        engine.flagReview(locked, entry.getStep() + "_APPLY_FAILED");
    }

    private Claim claim(UUID entryId) {
        UUID orderId = entries.findOrderIdById(entryId).orElse(null);
        if (orderId == null) return null;
        LockedOrder locked = locks.require(orderId);
        SagaOutboxEntry entry = entries.findById(entryId).orElseThrow();
        Instant now = clock.instant();
        if (entry.getStatus() != OutboxStatus.PENDING || entry.getNextAttemptAt().isAfter(now)) return null;
        entry.setAttempts(entry.getAttempts() + 1);
        entry.setNextAttemptAt(now.plus(properties.lease()));
        entries.save(entry);
        return new Claim(entryId, entry.getAttempts(), entry.getStep(), locked.leg(entry.getLegId()).getLegType(),
                SagaOutbox.request(entry));
    }

    private LegCallResult<?> call(Claim claim) {
        try {
            return switch (claim.step()) {
                case QUOTE -> providers.quote(claim.legType(), QuoteRequest.parseFrom(claim.request()));
                case HOLD -> providers.hold(claim.legType(), HoldRequest.parseFrom(claim.request()));
                case CONFIRM -> providers.confirm(claim.legType(), ConfirmRequest.parseFrom(claim.request()));
                case RELEASE -> providers.release(claim.legType(), ReleaseRequest.parseFrom(claim.request()));
                case CANCEL -> providers.cancel(claim.legType(), CancelRequest.parseFrom(claim.request()));
            };
        } catch (InvalidProtocolBufferException corrupt) {
            return new LegCallResult.Failure<>(LegCallFailure.NON_RETRYABLE, null, "STORED_REQUEST_UNREADABLE");
        } catch (RuntimeException unexpected) {
            // Failures before the request left (token, channel) are indistinguishable from transport errors here.
            return new LegCallResult.Failure<>(LegCallFailure.UNKNOWN_OUTCOME, null, unexpected.getClass().getSimpleName());
        }
    }

    private void complete(Claim claim, LegCallResult<?> result) {
        UUID orderId = entries.findOrderIdById(claim.entryId()).orElseThrow();
        LockedOrder locked = locks.require(orderId);
        SagaOutboxEntry entry = entries.findById(claim.entryId()).orElseThrow();
        if (entry.getStatus() != OutboxStatus.PENDING || entry.getAttempts() != claim.attempt()) return;

        if (result instanceof LegCallResult.Success<?> success) {
            if (engine.apply(locked, entry, success.response()) == SagaEngine.Applied.APPLIED) {
                entry.setStatus(OutboxStatus.COMPLETED);
                entry.setOutcome(outcomeName(success.response()));
                entry.setLastError(null);
                entry.setCompletedAt(clock.instant());
                entries.save(entry);
                return;
            }
            failed(locked, entry, LegCallFailure.UNKNOWN_OUTCOME, "INVALID_RESPONSE " + outcomeName(success.response()));
            return;
        }
        LegCallResult.Failure<?> failure = (LegCallResult.Failure<?>) result;
        failed(locked, entry, failure.kind(), failure.kind() + (failure.code() == null ? "" : " " + failure.code())
                + (failure.description() == null ? "" : ": " + failure.description()));
    }

    private void failed(LockedOrder locked, SagaOutboxEntry entry, LegCallFailure kind, String error) {
        entry.setLastError(truncate(error));
        boolean exhausted = entry.getAttempts() >= properties.maxAttempts();
        if (kind.retryable() && !(exhausted && entry.getStep() == SagaStep.QUOTE)) {
            entry.setNextAttemptAt(clock.instant().plus(exhausted ? properties.retryMax() : properties.backoff(entry.getAttempts())));
            entries.save(entry);
            if (exhausted) {
                engine.flagReview(locked, entry.getStep() + "_RETRY_LIMIT");
                if (entry.getAttempts() == properties.maxAttempts()) {
                    log.warn("[SAGA_RETRY_LIMIT] order {} leg {} step {} keeps retrying: {}", entry.getOrderId(),
                            entry.getLegId(), entry.getStep(), kind);
                }
            }
            return;
        }
        if (entry.getStep() == SagaStep.QUOTE) {
            entry.setStatus(OutboxStatus.FAILED);
            entry.setCompletedAt(clock.instant());
            entries.save(entry);
            engine.quoteUnavailable(locked, locked.leg(entry.getLegId()));
            return;
        }
        // A rejected command is never turned into a leg failure: an admin has to look (D14).
        entry.setStatus(OutboxStatus.REVIEW_REQUIRED);
        entries.save(entry);
        engine.flagReview(locked, entry.getStep() + "_" + kind.name());
        log.warn("[SAGA_REVIEW_REQUIRED] order {} leg {} step {} after {} attempts: {}", entry.getOrderId(),
                entry.getLegId(), entry.getStep(), entry.getAttempts(), kind);
    }

    private static String truncate(String error) {
        return error.length() > 500 ? error.substring(0, 500) : error;
    }

    private static String outcomeName(Object response) {
        ProtocolMessageEnum outcome = switch (response) {
            case QuoteResponse r -> r.getOutcome();
            case HoldResponse r -> r.getOutcome();
            case ConfirmResponse r -> r.getOutcome();
            case ReleaseResponse r -> r.getOutcome();
            case CancelResponse r -> r.getOutcome();
            default -> null;
        };
        if (outcome == null) return "UNKNOWN";
        String name = ((Enum<?>) outcome).name();
        int marker = name.indexOf("_OUTCOME_");
        return marker < 0 ? name : name.substring(marker + "_OUTCOME_".length());
    }
}
