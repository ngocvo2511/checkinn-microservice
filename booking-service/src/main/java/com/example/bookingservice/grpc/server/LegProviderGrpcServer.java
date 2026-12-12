package com.example.bookingservice.grpc.server;

import com.checkinn.leg.v1.CancelOutcome;
import com.checkinn.leg.v1.CancelRequest;
import com.checkinn.leg.v1.CancelResponse;
import com.checkinn.leg.v1.ConfirmOutcome;
import com.checkinn.leg.v1.ConfirmRequest;
import com.checkinn.leg.v1.ConfirmResponse;
import com.checkinn.leg.v1.HoldOutcome;
import com.checkinn.leg.v1.HoldRequest;
import com.checkinn.leg.v1.HoldResponse;
import com.checkinn.leg.v1.HotelRooms;
import com.checkinn.leg.v1.LegItem;
import com.checkinn.leg.v1.LegProviderGrpc;
import com.checkinn.leg.v1.LegQuote;
import com.checkinn.leg.v1.QuoteOutcome;
import com.checkinn.leg.v1.QuoteRequest;
import com.checkinn.leg.v1.QuoteResponse;
import com.checkinn.leg.v1.ReleaseOutcome;
import com.checkinn.leg.v1.ReleaseRequest;
import com.checkinn.leg.v1.ReleaseResponse;
import com.example.bookingservice.admission.HoldAdmission;
import com.example.bookingservice.admission.InventoryBusyException;
import com.example.bookingservice.leg.HotelLegService;
import com.example.bookingservice.leg.HotelLegService.Quote;
import com.example.bookingservice.leg.HotelLegService.Rooms;
import com.example.bookingservice.leg.LegCommandReceipts;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import lombok.extern.slf4j.Slf4j;
import net.devh.boot.grpc.server.service.GrpcService;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Hotel rooms as an order leg. Only the order-service identity reaches this service (OrderServiceAuthInterceptor),
 * which is why owner_user_id is trusted here: order-service took it from the guest's signed JWT at checkout.
 */
@Slf4j
@GrpcService
public class LegProviderGrpcServer extends LegProviderGrpc.LegProviderImplBase {

    private final HotelLegService legs;
    private final LegCommandReceipts receipts;
    private final TransactionTemplate tx;
    private final HoldAdmission admission;

    public LegProviderGrpcServer(HotelLegService legs, LegCommandReceipts receipts, TransactionTemplate tx, HoldAdmission admission) {
        this.legs = legs;
        this.receipts = receipts;
        this.tx = tx;
        this.admission = admission;
    }

    @Override
    public void quote(QuoteRequest request, StreamObserver<QuoteResponse> observer) {
        respond(observer, () -> legs.quote(rooms(request.getItem()))
                .map(q -> QuoteResponse.newBuilder().setOutcome(QuoteOutcome.QUOTE_OUTCOME_QUOTED).setQuote(proto(q)).build())
                .orElseGet(() -> QuoteResponse.newBuilder().setOutcome(QuoteOutcome.QUOTE_OUTCOME_NOT_SELLABLE).build()));
    }

    @Override
    public void hold(HoldRequest request, StreamObserver<HoldResponse> observer) {
        respond(observer, () -> admission.withRoomType(roomTypeOf(request), () -> inTransaction(() -> {
            UUID commandId = uuid(request.getCommandId(), "command_id");
            return receipts.execute(commandId, "HOLD", request.toByteArray(), HoldResponse.parser(), () -> {
                Rooms rooms = rooms(request.getItem());
                if (!request.hasQuote()) throw invalid("quote is required");
                var result = legs.hold(new HotelLegService.HoldCommand(commandId, uuid(request.getOrderId(), "order_id"),
                        uuid(request.getOrderLegId(), "order_leg_id"), uuid(request.getOwnerUserId(), "owner_user_id"), rooms,
                        domain(request.getQuote()), contact(request)));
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
            });
        })));
    }

    private static String roomTypeOf(HoldRequest request) {
        return request.getItem().getItemCase() == LegItem.ItemCase.HOTEL ? request.getItem().getHotel().getRoomTypeId() : null;
    }

    @Override
    public void confirm(ConfirmRequest request, StreamObserver<ConfirmResponse> observer) {
        respond(observer, () -> inTransaction(() -> {
            UUID commandId = uuid(request.getCommandId(), "command_id");
            return receipts.execute(commandId, "CONFIRM", request.toByteArray(), ConfirmResponse.parser(), () -> {
                UUID holdRef = uuid(request.getHoldRef(), "hold_ref");
                if (request.getPaidAmount() < 0) throw invalid("paid_amount must not be negative");
                var builder = ConfirmResponse.newBuilder().setOutcome(switch (legs.confirm(holdRef, commandId, request.getPaidAmount())) {
                    case CONFIRMED -> ConfirmOutcome.CONFIRM_OUTCOME_CONFIRMED;
                    case HOLD_EXPIRED -> ConfirmOutcome.CONFIRM_OUTCOME_HOLD_EXPIRED;
                    case CONFLICT -> ConfirmOutcome.CONFIRM_OUTCOME_CONFLICT;
                });
                if (builder.getOutcome() == ConfirmOutcome.CONFIRM_OUTCOME_CONFIRMED) builder.setLegRef(holdRef.toString());
                return builder.build();
            });
        }));
    }

    @Override
    public void release(ReleaseRequest request, StreamObserver<ReleaseResponse> observer) {
        respond(observer, () -> inTransaction(() -> receipts.execute(uuid(request.getCommandId(), "command_id"), "RELEASE",
                request.toByteArray(), ReleaseResponse.parser(), () -> {
                    UUID holdRef = uuid(request.getHoldRef(), "hold_ref");
                    if (legs.release(holdRef) == HotelLegService.ReleaseOutcome.ALREADY_CONFIRMED)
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
                        case CANCEL_INITIATOR_GUEST -> HotelLegService.Initiator.GUEST;
                        case CANCEL_INITIATOR_COMPENSATION -> HotelLegService.Initiator.COMPENSATION;
                        default -> throw invalid("initiator is required");
                    };
                    var result = legs.cancel(uuid(request.getLegRef(), "leg_ref"), initiator);
                    return CancelResponse.newBuilder()
                            .setOutcome(result.cancelled() ? CancelOutcome.CANCEL_OUTCOME_CANCELLED : CancelOutcome.CANCEL_OUTCOME_NOT_CANCELLABLE)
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
        } catch (InventoryBusyException busy) {
            observer.onError(Status.UNAVAILABLE.withDescription(InventoryBusyException.CODE).asRuntimeException());
            return;
        } catch (LegCommandReceipts.IdempotencyConflict conflict) {
            observer.onError(Status.ALREADY_EXISTS.withDescription("IDEMPOTENCY_CONFLICT").asRuntimeException());
            return;
        } catch (HotelLegService.UnknownLeg unknown) {
            observer.onError(Status.NOT_FOUND.withDescription(unknown.getMessage()).asRuntimeException());
            return;
        } catch (HotelLegService.InvalidCommand invalid) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription(invalid.getMessage()).asRuntimeException());
            return;
        } catch (HotelLegService.LegAlreadyHeld held) {
            observer.onError(Status.FAILED_PRECONDITION.withDescription(held.getMessage()).asRuntimeException());
            return;
        } catch (HotelLegService.Unavailable | TransactionException unavailable) {
            unavailable(observer, unavailable);
            return;
        } catch (DataAccessException storage) {
            // A failed flush or commit may follow a hotel-service effect, so the outcome is unknown: the caller must
            // retry the same command_id. Only integrity violations are deterministic.
            if (storage instanceof DataIntegrityViolationException) {
                log.error("[LEG_PROVIDER] Integrity violation {}", storage.getClass().getSimpleName(), storage);
                observer.onError(Status.INTERNAL.withDescription("Unexpected error").asRuntimeException());
            } else {
                unavailable(observer, storage);
            }
            return;
        } catch (RuntimeException unexpected) {
            log.error("[LEG_PROVIDER] Unexpected {}", unexpected.getClass().getSimpleName(), unexpected);
            observer.onError(Status.INTERNAL.withDescription("Unexpected error").asRuntimeException());
            return;
        }
        observer.onNext(response);
        observer.onCompleted();
    }

    private static void unavailable(StreamObserver<?> observer, RuntimeException cause) {
        log.warn("[LEG_PROVIDER] Outcome unknown: {}", cause.getClass().getSimpleName());
        observer.onError(Status.UNAVAILABLE.withDescription("Dependency unavailable").asRuntimeException());
    }

    private static final java.util.regex.Pattern PHONE = java.util.regex.Pattern.compile("^\\+?[0-9]{7,15}$");

    private static HotelLegService.Contact contact(HoldRequest request) {
        if (!request.hasContact()) throw invalid("contact is required");
        var contact = request.getContact();
        String name = contact.getFullName().strip(), email = contact.getEmail().strip(), phone = contact.getPhone().strip();
        if (name.isEmpty() || name.length() > 255) throw invalid("contact.full_name is required");
        if (email.isEmpty() || email.length() > 255 || !email.contains("@")) throw invalid("contact.email is required");
        if (!phone.isEmpty() && !PHONE.matcher(phone).matches()) throw invalid("contact.phone is invalid");
        return new HotelLegService.Contact(name, email, phone);
    }

    private static Rooms rooms(LegItem item) {
        if (item.getItemCase() != LegItem.ItemCase.HOTEL) throw invalid("This provider sells hotel rooms only");
        HotelRooms hotel = item.getHotel();
        if (hotel.getQuantity() < 1) throw invalid("quantity must be positive");
        if (hotel.getAdults() < 1 || hotel.getChildren() < 0) throw invalid("at least one adult is required");
        return new Rooms(uuid(hotel.getHotelId(), "hotel_id"), uuid(hotel.getRoomTypeId(), "room_type_id"),
                date(hotel.getCheckInDate(), "check_in_date"), date(hotel.getCheckOutDate(), "check_out_date"),
                hotel.getQuantity(), hotel.getAdults(), hotel.getChildren());
    }

    private static UUID uuid(String value, String field) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw invalid(field + " must be a UUID");
        }
    }

    private static LocalDate date(String value, String field) {
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException | NullPointerException e) {
            throw invalid(field + " must be an ISO-8601 date");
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
