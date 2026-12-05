package com.example.userservice.service;

import static com.example.userservice.dto.order.OrderLoyaltyErrorCode.*;

import com.example.userservice.dto.order.*;
import com.example.userservice.exception.OrderLoyaltyException;
import com.example.userservice.regulations.RegulationClient;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Deliberately not transactional: the regulations HTTP call runs while no connection or lock is held, and a replay
 * skips it so a stored result is returned even during a regulations outage. Never logs order or leg IDs, which
 * together with the user ID in the request would link a person to a trip.
 */
@Service
@RequiredArgsConstructor
public class OrderLoyaltyService {
    static final String METRIC = "loyalty.order_commands";

    private final OrderLoyaltyLedger ledger;
    private final RegulationClient regulations;
    private final MeterRegistry metrics;

    public OrderPointsReservationResponse reserve(OrderPointsReserveRequest request) {
        return measured(OrderLoyaltyCommandType.ORDER_RESERVE, () -> {
            require(request != null && request.commandId() != null && request.userId() != null && request.orderId() != null
                    && request.reservationId() != null && atLeast(request.pointsToUse(), 1) && atLeast(request.orderAmount(), 1)
                    && request.holdExpiresAt() != null);
            BigDecimal rate = ledger.isDecided(request.commandId(), request.reservationId(), OrderLoyaltyCommandType.ORDER_RESERVE)
                    ? null : rate(regulations::getRedemptionConversionRate);
            return ledger.reserve(request, rate);
        });
    }

    public OrderPointsReservationResponse get(UUID reservationId) {
        require(reservationId != null);
        return ledger.get(reservationId);
    }

    public OrderPointsReservationResponse commit(UUID reservationId, OrderPointsCommitRequest request) {
        return measured(OrderLoyaltyCommandType.ORDER_COMMIT, () -> {
            require(reservationId != null && request != null && request.commandId() != null && request.userId() != null
                    && request.orderId() != null && atLeast(request.points(), 1) && atLeast(request.discountAmount(), 0));
            return ledger.commit(reservationId, request);
        });
    }

    public OrderPointsReservationResponse release(UUID reservationId, OrderPointsReleaseRequest request) {
        return measured(OrderLoyaltyCommandType.ORDER_RELEASE, () -> {
            require(reservationId != null && request != null && request.commandId() != null && request.userId() != null
                    && request.orderId() != null);
            return ledger.release(reservationId, request);
        });
    }

    public OrderPointsReturnResponse returnPoints(UUID reservationId, OrderPointsReturnRequest request) {
        return measured(OrderLoyaltyCommandType.ORDER_RETURN, () -> {
            require(reservationId != null && request != null && request.commandId() != null && request.userId() != null
                    && request.orderId() != null && request.legId() != null && request.refundCommandId() != null
                    && atLeast(request.points(), 1) && atLeast(request.discountAmount(), 0));
            return ledger.returnPoints(reservationId, request);
        });
    }

    public OrderPointsEarnResponse earn(UUID legId, OrderPointsEarnRequest request) {
        return measured(OrderLoyaltyCommandType.ORDER_EARN, () -> {
            require(legId != null && request != null && request.commandId() != null && request.userId() != null
                    && request.orderId() != null && atLeast(request.netAmount(), 0));
            BigDecimal rate = request.netAmount() == 0 || ledger.isDecided(request.commandId(), legId, OrderLoyaltyCommandType.ORDER_EARN)
                    ? null : rate(regulations::getEarnConversionRate);
            return ledger.earn(legId, request, rate);
        });
    }

    private <T> T measured(OrderLoyaltyCommandType type, Supplier<OrderLoyaltyLedger.Result<T>> command) {
        String outcome = "error";
        try {
            var result = command.get();
            outcome = result.replayed() ? "replayed" : "applied";
            return result.body();
        } catch (OrderLoyaltyException rejected) {
            outcome = rejected.code().name().toLowerCase(Locale.ROOT);
            throw rejected;
        } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException storage) {
            outcome = "dependency_unavailable";
            throw storage;
        } finally {
            metrics.counter(METRIC, "type", type.name(), "outcome", outcome).increment();
        }
    }

    private static BigDecimal rate(Supplier<BigDecimal> read) {
        try {
            BigDecimal rate = read.get();
            if (rate != null && rate.signum() > 0) return rate;
        } catch (ResponseStatusException | org.springframework.web.client.RestClientException unavailable) {
            // Falls through: no invented fallback rate may price a financial command.
        }
        throw new OrderLoyaltyException(DEPENDENCY_UNAVAILABLE, "Points conversion rate unavailable");
    }

    private static boolean atLeast(Long value, long minimum) { return value != null && value >= minimum; }

    private static void require(boolean valid) {
        if (!valid) throw new OrderLoyaltyException(INVALID_REQUEST, "Invalid order loyalty command");
    }
}
