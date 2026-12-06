package com.example.orderservice.repository;

import com.example.orderservice.domain.ManualRefundRequest;
import com.example.orderservice.domain.ManualRefundState;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface ManualRefundRequestRepository extends JpaRepository<ManualRefundRequest, UUID> {

    Optional<ManualRefundRequest> findByCommandId(UUID commandId);

    Page<ManualRefundRequest> findByStateOrderByCreatedAtAsc(ManualRefundState state, Pageable pageable);

    @Query("select m.orderId from ManualRefundRequest m where m.id = :id")
    Optional<UUID> findOrderIdById(@Param("id") UUID id);

    /** Call only after the order lock: an admin decision nudges the order's refund in the same transaction. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from ManualRefundRequest m where m.id = :id")
    Optional<ManualRefundRequest> findByIdForUpdate(@Param("id") UUID id);
}
