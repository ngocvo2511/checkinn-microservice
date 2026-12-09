package com.example.orderservice.repository;

import com.example.orderservice.domain.EventOutboxStatus;
import com.example.orderservice.domain.OrderEventOutboxEntry;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderEventOutboxRepository extends JpaRepository<OrderEventOutboxEntry, UUID> {

    List<OrderEventOutboxEntry> findByStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAsc(
            EventOutboxStatus status, Instant now, Pageable pageable);

    @Query("select e.id from OrderEventOutboxEntry e where e.status = :status and e.nextAttemptAt <= :now order by e.nextAttemptAt")
    List<UUID> findDueIds(@Param("status") EventOutboxStatus status, @Param("now") Instant now, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from OrderEventOutboxEntry e where e.id = :id")
    Optional<OrderEventOutboxEntry> findByIdForUpdate(@Param("id") UUID id);

    /** SKIP LOCKED lets several instances relay in parallel without publishing one row twice at the same time. */
    @Query(value = """
            select * from order_event_outbox
            where id = :id and status = 'PENDING' and next_attempt_at <= :now
            for update skip locked
            """, nativeQuery = true)
    Optional<OrderEventOutboxEntry> claimDue(@Param("id") UUID id, @Param("now") Instant now);
}
