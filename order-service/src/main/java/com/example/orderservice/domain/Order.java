package com.example.orderservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/** Entity name differs from the class because ORDER is a reserved word in JPQL. */
@Getter
@Setter
@Entity(name = "TravelOrder")
@Table(name = "orders")
public class Order extends AuditedEntity {

    public static final int MAX_REPLACEMENTS = 2;

    @Column(name = "owner_user_id", nullable = false, updatable = false)
    private UUID ownerUserId;

    @Column(name = "trip_id", updatable = false)
    private UUID tripId;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 32)
    private OrderState state;

    @Column(name = "idempotency_key", nullable = false, updatable = false, length = 100)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false, updatable = false, length = 64)
    private String requestHash;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency = "VND";

    @Column(name = "gross_amount", nullable = false)
    private long grossAmount;

    @Column(name = "discount_amount", nullable = false)
    private long discountAmount;

    @Column(name = "net_amount", nullable = false)
    private long netAmount;

    @Column(name = "contact_name", nullable = false, length = 255)
    private String contactName;

    @Column(name = "contact_email", nullable = false, length = 255)
    private String contactEmail;

    @Column(name = "contact_phone", nullable = false, length = 20)
    private String contactPhone;

    @Column(name = "points_used", nullable = false)
    private long pointsUsed;

    @Column(name = "points_reservation_id")
    private UUID pointsReservationId;

    @Enumerated(EnumType.STRING)
    @Column(name = "points_state", length = 16)
    private PointsState pointsState;

    /** Bumped each time the guest changes the points to redeem, so reserve/release command IDs never repeat. */
    @Column(name = "points_generation", nullable = false)
    private int pointsGeneration;

    @Column(name = "expires_at")
    private Instant expiresAt;

    /**
     * Latest moment a HOLDING order may wait for hold outcomes before the expiry scheduler abandons it, even if
     * some outcomes are still unknown. Reset whenever the order re-enters HOLDING (replacement).
     */
    @Column(name = "holding_deadline", nullable = false)
    private Instant holdingDeadline;

    @Column(name = "replacements_used", nullable = false)
    private int replacementsUsed;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "needs_review", nullable = false)
    private boolean needsReview;

    @Column(name = "review_reason", length = 200)
    private String reviewReason;
}
