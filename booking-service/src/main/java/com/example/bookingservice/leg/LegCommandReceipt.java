package com.example.bookingservice.leg;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "leg_command_receipts")
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class LegCommandReceipt {

    @Id
    @Column(name = "command_id")
    private UUID commandId;

    @Column(nullable = false, length = 16, updatable = false)
    private String operation;

    @Column(name = "request_hash", nullable = false, length = 64, updatable = false)
    private String requestHash;

    @Column(nullable = false, updatable = false)
    private byte[] response;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
