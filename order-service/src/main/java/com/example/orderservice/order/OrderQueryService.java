package com.example.orderservice.order;

import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.OutboxStatus;
import com.example.orderservice.domain.PointsState;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundState;
import com.example.orderservice.domain.SagaOutboxEntry;
import com.example.orderservice.repository.AllocationRepository;
import com.example.orderservice.repository.OrderLegRepository;
import com.example.orderservice.repository.OrderPaymentRepository;
import com.example.orderservice.repository.OrderRepository;
import com.example.orderservice.repository.OrderTransitionRepository;
import com.example.orderservice.repository.RefundRepository;
import com.example.orderservice.repository.SagaOutboxRepository;
import com.example.orderservice.saga.LegSchedule;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.security.OwnerAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class OrderQueryService {

    private final OrderRepository orders;
    private final OrderLegRepository legs;
    private final AllocationRepository allocations;
    private final OrderPaymentRepository payments;
    private final RefundRepository refunds;
    private final OrderTransitionRepository transitions;
    private final SagaOutboxRepository outbox;

    @Transactional(readOnly = true)
    public OrderViews.OrderDetail detail(UUID orderId, CurrentUser user) {
        return detail(OwnerAccess.readable(orders.findById(orderId), Order::getOwnerUserId, user));
    }

    @Transactional(readOnly = true)
    public OrderViews.OrderDetail detail(Order order) {
        UUID id = order.getId();
        List<OrderLeg> orderLegs = legs.findByOrderIdOrderByCreatedAtAsc(id);
        Map<UUID, Allocation> byLeg = allocations.findByOrderId(id).stream()
                .collect(Collectors.toMap(Allocation::getLegId, Function.identity()));
        List<Refund> orderRefunds = refunds.findByOrderIdOrderByCreatedAtDesc(id);
        Map<UUID, SagaOutboxEntry> pending = outbox.findByOrderIdAndStatus(id, OutboxStatus.PENDING).stream()
                .collect(Collectors.toMap(SagaOutboxEntry::getLegId, Function.identity(), (a, b) -> a));
        Map<UUID, UUID> replacedBy = orderLegs.stream().filter(l -> l.getReplacesLegId() != null)
                .collect(Collectors.toMap(OrderLeg::getReplacesLegId, OrderLeg::getId));
        Map<UUID, UUID> legOfAllocation = byLeg.values().stream().collect(Collectors.toMap(Allocation::getId, Allocation::getLegId));

        List<OrderViews.LegView> legViews = orderLegs.stream().map(leg -> {
            Allocation a = byLeg.get(leg.getId());
            SagaOutboxEntry step = pending.get(leg.getId());
            return new OrderViews.LegView(leg.getId(), leg.getLegType(), leg.getState(), leg.isRequired(), leg.getTripItemId(),
                    leg.getReplacesLegId(), replacedBy.get(leg.getId()), leg.getProviderItem(), leg.getDisplay(),
                    leg.getUnitPrice(), leg.getTotalPrice(), leg.getHoldExpiresAt(), leg.getPolicyCode(), leg.getPolicyVersion(),
                    leg.getFailureCode(), leg.getCancelInitiator(), leg.getCancelReason(),
                    a == null ? null : new OrderViews.AllocationView(a.getGrossAmount(), a.getDiscountAmount(), a.getNetAmount(),
                            a.getRefundedAmount(), a.getPointsAllocated()),
                    step == null ? null : step.getStep(), leg.getServiceStartsAt(), leg.getServiceEndsAt(), leg.getCompletedAt());
        }).toList();

        return new OrderViews.OrderDetail(id, order.getTripId(), order.getTitle(), order.getState(), order.getCurrency(),
                order.getGrossAmount(), order.getDiscountAmount(), order.getNetAmount(), refunded(orderRefunds),
                points(order),
                order.getExpiresAt(), order.getReplacementsUsed(), Order.MAX_REPLACEMENTS - order.getReplacementsUsed(),
                order.isNeedsReview(),
                new OrderViews.Contact(order.getContactName(), order.getContactEmail(), order.getContactPhone()),
                order.getPaidAt(), order.getCreatedAt(), order.getUpdatedAt(), legViews,
                payments.findByOrderIdOrderByCreatedAtDesc(id).stream().map(p -> new OrderViews.PaymentView(p.getId(), p.getState(),
                        p.getAmount(), p.getExpiresAt(), p.getPaidAt(), p.isLate(), p.getCreatedAt())).toList(),
                orderRefunds.stream().map(r -> new OrderViews.RefundView(r.getId(),
                        r.getAllocationId() == null ? null : legOfAllocation.get(r.getAllocationId()), r.getAmount(),
                        r.getPointsReturned(), r.getReason(), r.getState(), r.getExternalRef(), r.getExecutionNo(), r.getCreatedAt(),
                        r.getCompletedAt())).toList(),
                transitions.findByOrderIdOrderByIdDesc(id, PageRequest.of(0, 50)).stream()
                        .map(t -> new OrderViews.TransitionView(t.getEntity().name(), t.getLegId(), t.getFromState(),
                                t.getToState(), t.getReason(), t.getOccurredAt())).toList());
    }

    @Transactional(readOnly = true)
    public OrderViews.Page<OrderViews.OrderSummary> list(CurrentUser user, Collection<OrderState> states, int page, int size) {
        PageRequest request = PageRequest.of(page, size);
        org.springframework.data.domain.Page<Order> found = states.isEmpty()
                ? orders.findByOwnerUserIdOrderByCreatedAtDesc(user.id(), request)
                : orders.findByOwnerUserIdAndStateInOrderByCreatedAtDesc(user.id(), states, request);
        List<OrderViews.OrderSummary> items = found.getContent().stream().map(this::summary).toList();
        return new OrderViews.Page<>(items, page, size, found.getTotalElements());
    }

    private OrderViews.OrderSummary summary(Order order) {
        List<OrderLeg> current = legs.findByOrderIdOrderByCreatedAtAsc(order.getId()).stream()
                .filter(l -> l.getState() != LegState.DROPPED).toList();
        List<OrderLeg> live = current.stream()
                .filter(l -> current.stream().noneMatch(other -> l.getId().equals(other.getReplacesLegId()))).toList();
        return new OrderViews.OrderSummary(order.getId(), order.getTripId(), order.getTitle(), order.getState(),
                order.getCurrency(), order.getNetAmount(), refunded(refunds.findByOrderIdOrderByCreatedAtDesc(order.getId())),
                live.size(), live.stream().map(OrderLeg::getLegType).distinct().sorted().toList(),
                live.stream().map(OrderLeg::getServiceStartsAt).filter(Objects::nonNull).min(Comparator.naturalOrder())
                        .map(start -> start.atZone(LegSchedule.SERVICE_ZONE).toLocalDate()).orElse(null),
                order.getExpiresAt(), order.getCreatedAt(), order.getUpdatedAt());
    }

    private static long refunded(List<Refund> refunds) {
        return refunds.stream().filter(r -> r.getState() == RefundState.SUCCEEDED).mapToLong(Refund::getAmount).sum();
    }

    /** A released reservation (or one still being placed) gives no discount, so the order shows no points. */
    private static OrderViews.Points points(Order order) {
        if (order.getPointsState() != PointsState.HELD && order.getPointsState() != PointsState.COMMITTED) return null;
        return new OrderViews.Points(order.getPointsUsed(), order.getDiscountAmount(), order.getPointsState());
    }
}
