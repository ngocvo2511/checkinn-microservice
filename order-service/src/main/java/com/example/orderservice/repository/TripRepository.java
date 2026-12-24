package com.example.orderservice.repository;

import com.example.orderservice.domain.Trip;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface TripRepository extends JpaRepository<Trip, UUID> {

    Page<Trip> findByOwnerUserIdOrderByStartDateDescIdAsc(UUID ownerUserId, Pageable pageable);

    Optional<Trip> findByOwnerUserIdAndSourceRequestId(UUID ownerUserId, UUID sourceRequestId);

    Optional<Trip> findByIdAndOwnerUserId(UUID id, UUID ownerUserId);

    /** Every trip mutation takes this first (then days, then items), so range edits and item writes serialise. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Trip t where t.id = :id")
    Optional<Trip> findByIdForUpdate(@Param("id") UUID id);
}
