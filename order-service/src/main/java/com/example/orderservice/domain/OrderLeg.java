package com.example.orderservice.domain;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** hold_ref and leg_ref are provider-internal and must never be exposed to clients. */
@Getter
@Setter
@Entity
@Table(name = "order_legs")
public class OrderLeg extends AuditedEntity {

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "leg_type", nullable = false, updatable = false, length = 16)
    private LegType legType;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 32)
    private LegState state;

    @Column(name = "required", nullable = false)
    private boolean required;

    @Column(name = "replaces_leg_id", updatable = false)
    private UUID replacesLegId;

    @Column(name = "generation", nullable = false)
    private int generation = 1;

    @Column(name = "trip_item_id", updatable = false)
    private UUID tripItemId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "provider_item", nullable = false, columnDefinition = "jsonb")
    private JsonNode providerItem;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "display", nullable = false, columnDefinition = "jsonb")
    private JsonNode display;

    @Column(name = "unit_price")
    private Long unitPrice;

    @Column(name = "total_price")
    private Long totalPrice;

    @Column(name = "currency", length = 3)
    private String currency;

    @Column(name = "quote_expires_at")
    private Instant quoteExpiresAt;

    @Column(name = "policy_code", length = 64)
    private String policyCode;

    @Column(name = "policy_version")
    private Integer policyVersion;

    @Column(name = "hold_ref", length = 100)
    private String holdRef;

    @Column(name = "hold_expires_at")
    private Instant holdExpiresAt;

    @Column(name = "leg_ref", length = 100)
    private String legRef;

    @Enumerated(EnumType.STRING)
    @Column(name = "failure_code", length = 32)
    private LegFailureCode failureCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "cancel_initiator", length = 16)
    private CancelInitiator cancelInitiator;

    @Column(name = "cancel_reason", length = 64)
    private String cancelReason;

    @Column(name = "provider_refundable_amount")
    private Long providerRefundableAmount;

    @Column(name = "service_starts_at")
    private Instant serviceStartsAt;

    @Column(name = "service_ends_at")
    private Instant serviceEndsAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "reminder_queued_at")
    private Instant reminderQueuedAt;

    @Column(name = "reminder_skip_reason", length = 32)
    private String reminderSkipReason;
}
