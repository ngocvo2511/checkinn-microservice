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

/**
 * A re-hold taken in hotel-service during Confirm, recorded before it is confirmed. Its own table, without a
 * foreign key, because it is written while the Confirm transaction holds the booking row FOR UPDATE.
 */
@Entity
@Table(name = "leg_pending_holds")
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class LegPendingHold {

    @Id
    @Column(name = "hold_id")
    private UUID holdId;

    @Column(name = "booking_id", nullable = false, updatable = false)
    private UUID bookingId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
