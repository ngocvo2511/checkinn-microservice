package com.example.orderservice.domain;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/** A9: an admin acknowledged the attention causes of an order that have no other admin action. Append-only. */
@Getter
@Setter
@Entity
@Table(name = "order_attention_acks")
public class OrderAttentionAck extends AuditedEntity {

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    /** Comma-separated attention reasons. */
    @Column(name = "reasons", nullable = false, updatable = false, length = 200)
    private String reasons;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "leg_ids", nullable = false, updatable = false, columnDefinition = "jsonb")
    private JsonNode legIds;

    @Column(name = "note", nullable = false, updatable = false, length = 500)
    private String note;

    @Column(name = "acknowledged_at", nullable = false, updatable = false)
    private Instant acknowledgedAt;

    @Column(name = "acknowledged_by", nullable = false, updatable = false)
    private UUID acknowledgedBy;
}
