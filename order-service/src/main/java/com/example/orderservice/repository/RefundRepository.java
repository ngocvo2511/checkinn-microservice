package com.example.orderservice.repository;

import com.example.orderservice.domain.Refund;
import com.example.orderservice.domain.RefundState;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RefundRepository extends JpaRepository<Refund, UUID> {

    /** Call only after the order and leg locks. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Refund r where r.orderId = :orderId order by r.id")
    List<Refund> findByOrderIdForUpdate(@Param("orderId") UUID orderId);

    Optional<Refund> findByCommandId(UUID commandId);

    List<Refund> findByOrderIdOrderByCreatedAtDesc(UUID orderId);

    List<Refund> findByAllocationId(UUID allocationId);

    @Query("select r.orderId from Refund r where r.state = :state and r.nextAttemptAt <= :now order by r.nextAttemptAt")
    List<UUID> findDueOrderIds(@Param("state") RefundState state, @Param("now") Instant now, Pageable pageable);

    @Query("select r.id from Refund r where r.state in :states and r.nextAttemptAt <= :now order by r.nextAttemptAt")
    List<UUID> findDueIds(@Param("states") Collection<RefundState> states, @Param("now") Instant now, Pageable pageable);

    @Query("select r.orderId from Refund r where r.id = :id")
    Optional<UUID> findOrderIdById(@Param("id") UUID id);

    List<Refund> findByOrderIdIn(Collection<UUID> orderIds);
}
