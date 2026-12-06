package com.example.orderservice.admin;

import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.ManualRefundRequest;
import com.example.orderservice.domain.ManualRefundState;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderPayment;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.PaymentState;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundState;
import com.example.orderservice.order.OrderViews;
import com.example.orderservice.saga.SagaEngine;
import com.example.orderservice.repository.AllocationRepository;
import com.example.orderservice.repository.ManualRefundRequestRepository;
import com.example.orderservice.repository.OrderPaymentRepository;
import com.example.orderservice.repository.OrderRepository;
import com.example.orderservice.repository.OrderTransitionRepository;
import com.example.orderservice.repository.RefundRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Reads behind A1 (manual refund queue) and A4 (orders needing attention). */
@Service
@RequiredArgsConstructor
public class OrderAdminQueryService {

    private final ManualRefundRequestRepository requests;
    private final RefundRepository refunds;
    private final OrderRepository orders;
    private final OrderPaymentRepository payments;
    private final AllocationRepository allocations;
    private final OrderTransitionRepository transitions;

    @Transactional(readOnly = true)
    public OrderViews.Page<AdminViews.AdminRefundItem> refundQueue(ManualRefundState state, int page, int size) {
        Page<ManualRefundRequest> found = requests.findByStateOrderByCreatedAtAsc(state, PageRequest.of(page, size));
        List<ManualRefundRequest> rows = found.getContent();
        Map<UUID, Refund> refundById = byId(refunds.findAllById(ids(rows, ManualRefundRequest::getRefundId)), Refund::getId);
        Collection<Refund> refundRows = refundById.values();
        Map<UUID, Order> orderById = byId(orders.findAllById(ids(refundRows, Refund::getOrderId)), Order::getId);
        Map<UUID, OrderPayment> paymentById = byId(payments.findAllById(ids(refundRows, Refund::getPaymentId)), OrderPayment::getId);
        Map<UUID, Allocation> allocationById = byId(allocations.findAllById(ids(refundRows, Refund::getAllocationId)), Allocation::getId);
        List<AdminViews.AdminRefundItem> items = rows.stream().map(request -> {
            Refund refund = refundById.get(request.getRefundId());
            Allocation allocation = refund.getAllocationId() == null ? null : allocationById.get(refund.getAllocationId());
            return item(request, refund, orderById.get(refund.getOrderId()), paymentById.get(refund.getPaymentId()), allocation);
        }).toList();
        return new OrderViews.Page<>(items, page, size, found.getTotalElements());
    }

    public static AdminViews.AdminRefundItem item(ManualRefundRequest request, Refund refund, Order order, OrderPayment payment,
                                                  Allocation allocation) {
        return new AdminViews.AdminRefundItem(request.getId(), refund.getId(), refund.getOrderId(),
                allocation == null ? null : allocation.getLegId(), order.getOwnerUserId(), request.getAmount(),
                order.getCurrency(), refund.getReason(), request.getState(), refund.getState(), request.getExternalRef(),
                request.getFailureReason(),
                new AdminViews.RefundPayment(payment.getId(), payment.getPaidAt(), payment.getAmount(), payment.getProviderTransactionNo()),
                request.getCreatedAt(), request.getDecidedAt(), request.getDecidedBy());
    }

    @Transactional(readOnly = true)
    public OrderViews.Page<AdminViews.AdminAttentionOrder> attention(int page, int size) {
        Page<UUID> found = orders.findAttentionIds(PageRequest.of(page, size));
        List<UUID> ids = found.getContent();
        Map<UUID, Order> orderById = byId(orders.findAllById(ids), Order::getId);
        Map<UUID, List<Refund>> refundsByOrder = refunds.findByOrderIdIn(ids).stream()
                .collect(Collectors.groupingBy(Refund::getOrderId));
        Map<UUID, List<OrderPayment>> reviewPayments = payments.findByOrderIdInAndState(ids, PaymentState.REVIEW_REQUIRED).stream()
                .collect(Collectors.groupingBy(OrderPayment::getOrderId));
        Set<UUID> cancelledWhileConfirming = Set.copyOf(ids.isEmpty() ? List.of()
                : transitions.findOrderIdsWithReason(ids, SagaEngine.PROVIDER_CANCELLED_WHILE_CONFIRMING));
        List<AdminViews.AdminAttentionOrder> items = ids.stream().map(orderById::get).filter(Objects::nonNull)
                .map(order -> attentionOrder(order, refundsByOrder.getOrDefault(order.getId(), List.of()),
                        !reviewPayments.getOrDefault(order.getId(), List.of()).isEmpty(),
                        cancelledWhileConfirming.contains(order.getId())))
                .toList();
        return new OrderViews.Page<>(items, page, size, found.getTotalElements());
    }

    /**
     * A leg its provider cancelled while its Confirm was unanswered may now look confirmed, so the order stays
     * {@code CONFIRM_STUCK} after it leaves CONFIRMING; clients only know the existing reasons.
     */
    static AdminViews.AdminAttentionOrder attentionOrder(Order order, List<Refund> orderRefunds, boolean paymentUnderReview,
                                                         boolean cancelledWhileConfirming) {
        List<AdminViews.AttentionReason> reasons = new ArrayList<>();
        if (order.isNeedsReview() && order.getState() == OrderState.COMPENSATING) {
            reasons.add(AdminViews.AttentionReason.COMPENSATION_STUCK);
        }
        if (order.isNeedsReview() && (order.getState() == OrderState.PAID || order.getState() == OrderState.CONFIRMING
                || cancelledWhileConfirming)) {
            reasons.add(AdminViews.AttentionReason.CONFIRM_STUCK);
        }
        if (orderRefunds.stream().anyMatch(r -> r.getState() == RefundState.FAILED)) {
            reasons.add(AdminViews.AttentionReason.REFUND_FAILED);
        }
        if (orderRefunds.stream().anyMatch(r -> r.getState() == RefundState.REVIEW_REQUIRED)) {
            reasons.add(AdminViews.AttentionReason.REFUND_REVIEW_REQUIRED);
        }
        if (paymentUnderReview) reasons.add(AdminViews.AttentionReason.PAYMENT_REVIEW_REQUIRED);
        long refunded = orderRefunds.stream().filter(r -> r.getState() == RefundState.SUCCEEDED).mapToLong(Refund::getAmount).sum();
        long open = orderRefunds.stream().filter(r -> r.getState() != RefundState.SUCCEEDED).mapToLong(Refund::getAmount).sum();
        return new AdminViews.AdminAttentionOrder(order.getId(), order.getOwnerUserId(), order.getTitle(), order.getState(),
                reasons, order.getReviewReason(), order.getNetAmount(), refunded, open, order.getUpdatedAt());
    }

    private static <T> List<UUID> ids(Collection<T> rows, Function<T, UUID> id) {
        return rows.stream().map(id).filter(Objects::nonNull).distinct().toList();
    }

    private static <T> Map<UUID, T> byId(List<T> rows, Function<T, UUID> id) {
        return rows.stream().collect(Collectors.toMap(id, Function.identity()));
    }
}
