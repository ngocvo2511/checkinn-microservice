package com.example.transportservice.grpc;

import com.checkinn.leg.v1.CancelInitiator;
import com.checkinn.leg.v1.CancelOutcome;
import com.checkinn.leg.v1.CancelRequest;
import com.checkinn.leg.v1.CancelResponse;
import com.checkinn.leg.v1.ConfirmOutcome;
import com.checkinn.leg.v1.ConfirmRequest;
import com.checkinn.leg.v1.ConfirmResponse;
import com.checkinn.leg.v1.HoldOutcome;
import com.checkinn.leg.v1.HoldRequest;
import com.checkinn.leg.v1.HoldResponse;
import com.checkinn.leg.v1.LegItem;
import com.checkinn.leg.v1.LegProviderGrpc;
import com.checkinn.leg.v1.LegQuote;
import com.checkinn.leg.v1.QuoteOutcome;
import com.checkinn.leg.v1.QuoteRequest;
import com.checkinn.leg.v1.QuoteResponse;
import com.checkinn.leg.v1.ReleaseOutcome;
import com.checkinn.leg.v1.ReleaseRequest;
import com.checkinn.leg.v1.ReleaseResponse;
import com.example.transportservice.service.CommandReceipts;
import com.example.transportservice.service.SeatInventoryService;
import com.example.transportservice.service.SeatInventoryService.Quote;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import lombok.extern.slf4j.Slf4j;
import net.devh.boot.grpc.server.service.GrpcService;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import java.util.function.Supplier;

@Slf4j
@GrpcService
public class LegProviderGrpcService extends LegProviderGrpc.LegProviderImplBase {

    private final SeatInventoryService inventory;
    private final CommandReceipts receipts;
    private final TransactionTemplate tx;

    public LegProviderGrpcService(SeatInventoryService inventory, CommandReceipts receipts, TransactionTemplate tx) {
        this.inventory = inventory;
        this.receipts = receipts;
        this.tx = tx;
    }

    @Override
    public void quote(QuoteRequest request, StreamObserver<QuoteResponse> observer) {
        respond(observer, () -> {
            var seats = bus(request.getItem());
            return inventory.quote(uuid(seats.getDepartureId(), "departure_id"), seats.getSeatCodesList())
                    .map(q -> QuoteResponse.newBuilder().setOutcome(QuoteOutcome.QUOTE_OUTCOME_QUOTED).setQuote(proto(q)).build())
                    .orElseGet(() -> QuoteResponse.newBuilder().setOutcome(QuoteOutcome.QUOTE_OUTCOME_NOT_SELLABLE).build());
        });
    }

    @Override
    public void hold(HoldRequest request, StreamObserver<HoldResponse> observer) {
        respond(observer, () -> inTransaction(() -> receipts.execute(uuid(request.getCommandId(), "command_id"), "HOLD",
                request.toByteArray(), HoldResponse.parser(), () -> {
                    var seats = bus(request.getItem());
                    if (!request.hasQuote()) throw invalid("quote is required");
                    var result = inventory.hold(new SeatInventoryService.HoldCommand(uuid(request.getOrderLegId(), "order_leg_id"),
                            uuid(request.getOwnerUserId(), "owner_user_id"), uuid(seats.getDepartureId(), "departure_id"),
                            seats.getSeatCodesList(), domain(request.getQuote())));
                    var builder = HoldResponse.newBuilder().setOutcome(switch (result.outcome()) {
                        case HELD -> HoldOutcome.HOLD_OUTCOME_HELD;
                        case CONFLICT -> HoldOutcome.HOLD_OUTCOME_CONFLICT;
                        case NOT_SELLABLE -> HoldOutcome.HOLD_OUTCOME_NOT_SELLABLE;
                        case PRICE_CHANGED -> HoldOutcome.HOLD_OUTCOME_PRICE_CHANGED;
                    });
                    if (result.holdRef() != null) builder.setHoldRef(result.holdRef().toString());
                    if (result.expiresAt() != null) builder.setExpiresAt(result.expiresAt().toString());
                    if (result.currentQuote() != null) builder.setCurrentQuote(proto(result.currentQuote()));
                    return builder.build();
                })));
    }

    @Override
    public void confirm(ConfirmRequest request, StreamObserver<ConfirmResponse> observer) {
        respond(observer, () -> inTransaction(() -> receipts.execute(uuid(request.getCommandId(), "command_id"), "CONFIRM",
                request.toByteArray(), ConfirmResponse.parser(), () -> {
                    UUID holdRef = uuid(request.getHoldRef(), "hold_ref");
                    var builder = ConfirmResponse.newBuilder().setOutcome(switch (inventory.confirm(holdRef)) {
                        case CONFIRMED -> ConfirmOutcome.CONFIRM_OUTCOME_CONFIRMED;
                        case HOLD_EXPIRED -> ConfirmOutcome.CONFIRM_OUTCOME_HOLD_EXPIRED;
                        case CONFLICT -> ConfirmOutcome.CONFIRM_OUTCOME_CONFLICT;
                    });
                    if (builder.getOutcome() == ConfirmOutcome.CONFIRM_OUTCOME_CONFIRMED) builder.setLegRef(holdRef.toString());
                    return builder.build();
                })));
    }

    @Override
    public void release(ReleaseRequest request, StreamObserver<ReleaseResponse> observer) {
        respond(observer, () -> inTransaction(() -> receipts.execute(uuid(request.getCommandId(), "command_id"), "RELEASE",
                request.toByteArray(), ReleaseResponse.parser(), () -> {
                    UUID holdRef = uuid(request.getHoldRef(), "hold_ref");
                    if (inventory.release(holdRef) == SeatInventoryService.ReleaseOutcome.ALREADY_CONFIRMED)
                        return ReleaseResponse.newBuilder().setOutcome(ReleaseOutcome.RELEASE_OUTCOME_ALREADY_CONFIRMED)
                                .setLegRef(holdRef.toString()).build();
                    return ReleaseResponse.newBuilder().setOutcome(ReleaseOutcome.RELEASE_OUTCOME_RELEASED).build();
                })));
    }

    @Override
    public void cancel(CancelRequest request, StreamObserver<CancelResponse> observer) {
        respond(observer, () -> inTransaction(() -> receipts.execute(uuid(request.getCommandId(), "command_id"), "CANCEL",
                request.toByteArray(), CancelResponse.parser(), () -> {
                    var initiator = switch (request.getInitiator()) {
                        case CANCEL_INITIATOR_GUEST -> SeatInventoryService.Initiator.GUEST;
                        case CANCEL_INITIATOR_COMPENSATION -> SeatInventoryService.Initiator.COMPENSATION;
                        default -> throw invalid("initiator is required");
                    };
                    var result = inventory.cancel(uuid(request.getLegRef(), "leg_ref"), initiator);
                    return CancelResponse.newBuilder()
                            .setOutcome(result.outcome() == SeatInventoryService.CancelOutcome.CANCELLED
                                    ? CancelOutcome.CANCEL_OUTCOME_CANCELLED : CancelOutcome.CANCEL_OUTCOME_NOT_CANCELLABLE)
                            .setRefundableAmount(result.refundable()).build();
                })));
    }

    private <R> R inTransaction(Supplier<R> work) {
        return tx.execute(status -> work.get());
    }

    private static <R> void respond(StreamObserver<R> observer, Supplier<R> work) {
        R response;
        try {
            response = work.get();
        } catch (StatusRuntimeException status) {
            observer.onError(status);
            return;
        } catch (CommandReceipts.IdempotencyConflict conflict) {
            observer.onError(Status.ALREADY_EXISTS.withDescription("IDEMPOTENCY_CONFLICT").asRuntimeException());
            return;
        } catch (SeatInventoryService.InvalidCommand invalid) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription(invalid.getMessage()).asRuntimeException());
            return;
        } catch (SeatInventoryService.UnknownHold unknown) {
            observer.onError(Status.NOT_FOUND.withDescription(unknown.getMessage()).asRuntimeException());
            return;
        } catch (TransientDataAccessException | DataAccessResourceFailureException unavailable) {
            log.warn("[LEG_PROVIDER] Storage unavailable: {}", unavailable.getClass().getSimpleName());
            observer.onError(Status.UNAVAILABLE.withDescription("Storage unavailable").asRuntimeException());
            return;
        } catch (RuntimeException unexpected) {
            log.error("[LEG_PROVIDER] Unexpected {}", unexpected.getClass().getSimpleName(), unexpected);
            observer.onError(Status.INTERNAL.withDescription("Unexpected error").asRuntimeException());
            return;
        }
        observer.onNext(response);
        observer.onCompleted();
    }

    private static com.checkinn.leg.v1.BusSeats bus(LegItem item) {
        if (item.getItemCase() != LegItem.ItemCase.BUS) throw invalid("This provider sells bus seats only");
        return item.getBus();
    }

    private static UUID uuid(String value, String field) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw invalid(field + " must be a UUID");
        }
    }

    private static StatusRuntimeException invalid(String message) {
        return Status.INVALID_ARGUMENT.withDescription(message).asRuntimeException();
    }

    private static Quote domain(LegQuote quote) {
        Instant expires;
        try {
            expires = quote.getQuoteExpiresAt().isEmpty() ? null : Instant.parse(quote.getQuoteExpiresAt());
        } catch (DateTimeParseException e) {
            throw invalid("quote_expires_at must be an ISO-8601 instant");
        }
        return new Quote(quote.getUnitPrice(), quote.getTotalPrice(), quote.getCurrency(), quote.getPolicyCode(),
                quote.getPolicyVersion(), expires);
    }

    private static LegQuote proto(Quote quote) {
        return LegQuote.newBuilder().setUnitPrice(quote.unitPrice()).setTotalPrice(quote.totalPrice())
                .setCurrency(quote.currency()).setPolicyCode(quote.policyCode()).setPolicyVersion(quote.policyVersion())
                .setQuoteExpiresAt(quote.expiresAt().toString()).build();
    }
}
