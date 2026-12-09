package com.example.orderservice.admin;

import com.example.orderservice.admin.AdminViews.AttentionReason;
import com.example.orderservice.domain.OrderAttentionAck;
import com.example.orderservice.repository.OrderAttentionAckRepository;
import com.example.orderservice.saga.LockedOrder;
import com.example.orderservice.saga.OrderLocks;
import com.example.orderservice.saga.SagaTransitions;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.web.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * A9: acknowledges the attention causes that have no other admin action, a provider cancellation during confirmation
 * and a refused guest cancel. Both are computed on read, so the acknowledgement only records a time: a cause stays
 * listed while its transition is newer than the latest acknowledgement, and a new one lists the order again.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminAttentionService {

    public static final String NOTHING_TO_ACKNOWLEDGE = "NOTHING_TO_ACKNOWLEDGE";
    public static final String ALREADY_ACKNOWLEDGED = "ATTENTION_ALREADY_ACKNOWLEDGED";
    public static final String ACKNOWLEDGED = "ADMIN_ATTENTION_ACKNOWLEDGED";

    private final OrderLocks locks;
    private final OrderAttentionAckRepository acks;
    private final SagaTransitions transitions;
    private final AttentionCauses causes;
    private final Clock clock;

    @Transactional
    public AdminViews.AdminAttentionAck acknowledge(UUID orderId, String noteInput, CurrentUser admin) {
        String note = AdminRefundService.required("note", noteInput, 500);
        LockedOrder locked = locks.lock(orderId).orElseThrow(ApiException::notFound);
        AttentionCauses.Facts facts = causes.of(locked);
        List<AttentionReason> reasons = new ArrayList<>();
        if (causes.providerCancelledWhileConfirming(facts)) reasons.add(AttentionReason.PROVIDER_CANCELLED_WHILE_CONFIRMING);
        List<UUID> legIds = causes.refusedGuestCancels(facts);
        if (!legIds.isEmpty()) reasons.add(AttentionReason.GUEST_CANCEL_STUCK);
        if (reasons.isEmpty()) {
            OrderAttentionAck latest = facts.latestAck().orElseThrow(() ->
                    ApiException.conflict(NOTHING_TO_ACKNOWLEDGE, "This order has nothing to acknowledge"));
            if (!latest.getNote().equals(note)) {
                throw ApiException.conflict(ALREADY_ACKNOWLEDGED, "This order was already acknowledged with another note");
            }
            return view(latest, locked);
        }
        OrderAttentionAck ack = new OrderAttentionAck();
        ack.setOrderId(orderId);
        ack.setReasons(String.join(",", reasons.stream().map(Enum::name).toList()));
        ArrayNode legs = JsonNodeFactory.instance.arrayNode();
        legIds.forEach(id -> legs.add(id.toString()));
        ack.setLegIds(legs);
        ack.setNote(note);
        ack.setAcknowledgedAt(clock.instant());
        ack.setAcknowledgedBy(admin.id());
        acks.save(ack);
        transitions.note(locked.order(), ACKNOWLEDGED);
        causes.clearIfResolved(locked);
        log.info("[ADMIN_ATTENTION_ACKNOWLEDGED] order {} acknowledgement {} by admin {}", orderId, ack.getId(), admin.id());
        return view(ack, locked);
    }

    private static AdminViews.AdminAttentionAck view(OrderAttentionAck ack, LockedOrder locked) {
        List<UUID> legIds = new ArrayList<>();
        for (JsonNode id : ack.getLegIds()) legIds.add(UUID.fromString(id.asText()));
        List<AttentionReason> reasons = Arrays.stream(ack.getReasons().split(",")).map(AttentionReason::valueOf).toList();
        return new AdminViews.AdminAttentionAck(ack.getOrderId(), reasons, legIds, ack.getNote(), ack.getAcknowledgedAt(),
                ack.getAcknowledgedBy(), !locked.order().isNeedsReview());
    }
}
