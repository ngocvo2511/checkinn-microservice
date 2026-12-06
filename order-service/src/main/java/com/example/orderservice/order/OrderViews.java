package com.example.orderservice.order;

import com.example.orderservice.domain.CancelInitiator;
import com.example.orderservice.domain.LegFailureCode;
import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.LegType;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.PaymentState;
import com.example.orderservice.domain.PointsState;
import com.example.orderservice.domain.RefundReason;
import com.example.orderservice.domain.RefundState;
import com.example.orderservice.domain.SagaStep;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Owner-facing shapes of api-contract 4.1. Provider references, txn refs and command ids are deliberately absent. */
public final class OrderViews {

    private OrderViews() {
    }

    public record Page<T>(List<T> items, int page, int size, long totalItems) {}

    public record Contact(String fullName, String email, String phone) {}

    public record Points(long points, long discountAmount, PointsState state) {}

    public record AllocationView(long grossAmount, long discountAmount, long netAmount, long refundedAmount, long pointsAllocated) {}

    public record LegView(UUID id, LegType type, LegState state, boolean required, UUID tripItemId, UUID replacesLegId,
                          UUID replacedByLegId, JsonNode selection, JsonNode display, Long unitPrice, Long totalPrice,
                          Instant holdExpiresAt, String policyCode, Integer policyVersion, LegFailureCode failureCode,
                          CancelInitiator cancelInitiator, String cancelReason, AllocationView allocation,
                          SagaStep pendingAction, Instant serviceStartsAt, Instant serviceEndsAt, Instant completedAt) {}

    public record PaymentView(UUID id, PaymentState state, long amount, Instant expiresAt, Instant paidAt, boolean late,
                              Instant createdAt) {}

    public record RefundView(UUID id, UUID legId, long amount, long pointsReturned, RefundReason reason, RefundState state,
                             String externalRef, int executionNo, Instant createdAt, Instant completedAt) {}

    public record TransitionView(String entity, UUID legId, String fromState, String toState, String reason, Instant occurredAt) {}

    public record OrderDetail(UUID id, UUID tripId, String title, OrderState state, String currency, long grossAmount,
                              long discountAmount, long netAmount, long refundedAmount, Points points, Instant expiresAt,
                              int replacementsUsed, int replacementsRemaining, boolean needsReview, Contact contact,
                              Instant paidAt, Instant createdAt, Instant updatedAt, List<LegView> legs,
                              List<PaymentView> payments, List<RefundView> refunds, List<TransitionView> transitions) {}

    /** {@code reason} is SERVICE_STARTED, NOT_CANCELLABLE or NOT_CONFIRMED when {@code cancellable} is false. */
    public record RefundQuoteLeg(UUID legId, LegType type, long netAmount, long alreadyRefunded, long providerRefundable,
                                 long refundableAmount, long pointsToReturn, String policyCode, Integer policyVersion,
                                 boolean cancellable, String reason) {}

    public record RefundQuote(UUID orderId, String currency, Instant quotedAt, long totalRefundable, List<RefundQuoteLeg> legs) {}

    public record OrderSummary(UUID id, UUID tripId, String title, OrderState state, String currency, long netAmount,
                               long refundedAmount, int legCount, List<LegType> legTypes, LocalDate firstServiceDate,
                               Instant expiresAt, Instant createdAt, Instant updatedAt) {}
}
