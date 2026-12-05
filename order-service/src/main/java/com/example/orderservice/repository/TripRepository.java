package com.example.orderservice.repository;

import com.example.orderservice.domain.Trip;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface TripRepository extends JpaRepository<Trip, UUID> {

    Page<Trip> findByOwnerUserIdOrderByStartDateDesc(UUID ownerUserId, Pageable pageable);

    Optional<Trip> findByIdAndOwnerUserId(UUID id, UUID ownerUserId);
}
