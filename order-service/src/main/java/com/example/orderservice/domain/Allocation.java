package com.example.orderservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.util.UUID;

/**
 * Frozen once the order is PAID. A refund reserves its amount when REQUESTED, moves it to refunded on SUCCEEDED and
 * releases it on FAILED; the database rejects refunded + reserved above net.
 */
@Getter
@Setter
@Entity
@Table(name = "allocations")
public class Allocation extends AuditedEntity {

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "leg_id", nullable = false, updatable = false)
    private UUID legId;

    @Column(name = "gross_amount", nullable = false)
    private long grossAmount;

    @Column(name = "discount_amount", nullable = false)
    private long discountAmount;

    @Column(name = "net_amount", nullable = false)
    private long netAmount;

    @Column(name = "refunded_amount", nullable = false)
    private long refundedAmount;

    @Column(name = "reserved_amount", nullable = false)
    private long reservedAmount;

    @Column(name = "points_allocated", nullable = false)
    private long pointsAllocated;
}
