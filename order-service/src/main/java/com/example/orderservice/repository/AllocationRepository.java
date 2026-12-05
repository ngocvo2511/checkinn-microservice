package com.example.orderservice.repository;

import com.example.orderservice.domain.Allocation;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AllocationRepository extends JpaRepository<Allocation, UUID> {

    /** Call only after the order and leg locks. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Allocation a where a.orderId = :orderId order by a.id")
    List<Allocation> findByOrderIdForUpdate(@Param("orderId") UUID orderId);

    List<Allocation> findByOrderId(UUID orderId);

    Optional<Allocation> findByLegId(UUID legId);
}
