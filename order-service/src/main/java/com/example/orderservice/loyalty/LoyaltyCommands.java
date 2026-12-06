package com.example.orderservice.loyalty;

import com.example.orderservice.domain.LoyaltyCommandKind;
import com.example.orderservice.domain.LoyaltyCommandStatus;
import com.example.orderservice.domain.OrderLoyaltyCommand;
import com.example.orderservice.repository.OrderLoyaltyCommandRepository;
import com.example.orderservice.saga.CommandIds;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/** order_loyalty_commands rows. Callers hold the order lock; recording is idempotent per command id. */
@Component
@RequiredArgsConstructor
public class LoyaltyCommands {

    private final OrderLoyaltyCommandRepository commands;
    private final Clock clock;

    public Optional<OrderLoyaltyCommand> find(LoyaltyCommandKind kind, UUID correlation) {
        return commands.findByCommandId(CommandIds.loyalty(kind, correlation));
    }

    public List<OrderLoyaltyCommand> of(UUID orderId) {
        return commands.findByOrderIdOrderByCreatedAtAsc(orderId);
    }

    public Optional<OrderLoyaltyCommand> pendingReserve(UUID orderId, UUID reservationId) {
        return find(LoyaltyCommandKind.RESERVE, reservationId).filter(c -> c.getStatus() == LoyaltyCommandStatus.PENDING);
    }

    public OrderLoyaltyCommand record(UUID orderId, LoyaltyCommandKind kind, UUID correlation, Consumer<OrderLoyaltyCommand> fill) {
        UUID commandId = CommandIds.loyalty(kind, correlation);
        return commands.findByCommandId(commandId).orElseGet(() -> {
            OrderLoyaltyCommand command = new OrderLoyaltyCommand();
            command.setCommandId(commandId);
            command.setOrderId(orderId);
            command.setKind(kind);
            command.setStatus(LoyaltyCommandStatus.PENDING);
            command.setNextAttemptAt(clock.instant());
            fill.accept(command);
            return commands.save(command);
        });
    }

    public OrderLoyaltyCommand release(UUID orderId, UUID reservationId) {
        return record(orderId, LoyaltyCommandKind.RELEASE, reservationId, c -> c.setReservationRef(reservationId));
    }
}
