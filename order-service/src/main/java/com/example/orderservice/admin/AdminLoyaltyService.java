package com.example.orderservice.admin;

import com.example.orderservice.domain.LoyaltyCommandStatus;
import com.example.orderservice.domain.OrderLoyaltyCommand;
import com.example.orderservice.repository.OrderLoyaltyCommandRepository;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.saga.OrderLocks;
import com.example.orderservice.saga.SagaTransitions;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.web.ApiException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A8: puts every REVIEW_REQUIRED loyalty command of an order back in the dispatcher's queue. The command id and the
 * stored input are untouched, so the request is the first send's, which user-service replays or applies once
 * (api-contract 6.2). Attempts restart because the retry limit is what parked or flagged it.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminLoyaltyService {

    public static final String REDRIVEN = "ADMIN_LOYALTY_REDRIVEN";

    private final OrderLocks locks;
    private final OrderLoyaltyCommandRepository commands;
    private final SagaTransitions transitions;
    private final AttentionCauses causes;
    private final Clock clock;

    @Transactional
    public AdminViews.AdminLoyaltyRedrive redrive(UUID orderId, CurrentUser admin) {
        LockedOrder locked = locks.lock(orderId).orElseThrow(ApiException::notFound);
        List<OrderLoyaltyCommand> parked = commands.findByOrderIdAndStatus(orderId, LoyaltyCommandStatus.REVIEW_REQUIRED);
        Instant now = clock.instant();
        for (OrderLoyaltyCommand command : parked) {
            command.setStatus(LoyaltyCommandStatus.PENDING);
            command.setAttempts(0);
            command.setNextAttemptAt(now);
            command.setCompletedAt(null);
            commands.save(command);
        }
        if (!parked.isEmpty()) transitions.note(locked.order(), REDRIVEN);
        boolean cleared = causes.clearIfResolved(locked);
        log.info("[ADMIN_LOYALTY_REDRIVE] order {} commands {} by admin {}", orderId, parked.size(), admin.id());
        return new AdminViews.AdminLoyaltyRedrive(orderId, parked.stream().map(c -> new AdminViews.AdminLoyaltyCommand(
                c.getCommandId(), c.getKind(), c.getLegId(), c.getRefundId(), c.getPoints(), c.getAttempts(), c.getLastError()))
                .toList(), cleared);
    }
}
