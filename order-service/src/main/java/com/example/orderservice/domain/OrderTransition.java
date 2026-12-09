package com.example.orderservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

/** Append-only audit row; states are stored as text so order and leg transitions share the table. */
@Getter
@NoArgsConstructor
@Entity
@Table(name = "order_transitions")
public class OrderTransition {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "leg_id", updatable = false)
    private UUID legId;

    @Enumerated(EnumType.STRING)
    @Column(name = "entity", nullable = false, updatable = false, length = 8)
    private TransitionEntity entity;

    @Column(name = "from_state", updatable = false, length = 32)
    private String fromState;

    @Column(name = "to_state", nullable = false, updatable = false, length = 32)
    private String toState;

    @Column(name = "reason", nullable = false, updatable = false, length = 64)
    private String reason;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    public static OrderTransition ofOrder(UUID orderId, OrderState from, OrderState to, String reason, Instant at) {
        return new OrderTransition(orderId, null, TransitionEntity.ORDER, from == null ? null : from.name(), to.name(), reason, at);
    }

    public static OrderTransition ofLeg(UUID orderId, UUID legId, LegState from, LegState to, String reason, Instant at) {
        return new OrderTransition(orderId, legId, TransitionEntity.LEG, from == null ? null : from.name(), to.name(), reason, at);
    }

    private OrderTransition(UUID orderId, UUID legId, TransitionEntity entity, String fromState, String toState,
                            String reason, Instant occurredAt) {
        this.orderId = orderId;
        this.legId = legId;
        this.entity = entity;
        this.fromState = fromState;
        this.toState = toState;
        this.reason = reason;
        this.occurredAt = occurredAt;
    }
}
