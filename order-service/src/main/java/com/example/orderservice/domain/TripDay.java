package com.example.orderservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@Entity
@Table(name = "trip_days")
public class TripDay extends VersionedEntity {

    @Column(name = "trip_id", nullable = false, updatable = false)
    private UUID tripId;

    @Column(name = "day_index", nullable = false)
    private int dayIndex;

    @Column(name = "day_date", nullable = false)
    private LocalDate dayDate;
}
