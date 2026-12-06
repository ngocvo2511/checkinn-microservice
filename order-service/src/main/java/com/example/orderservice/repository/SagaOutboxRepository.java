package com.example.orderservice.repository;

import com.example.orderservice.domain.OutboxStatus;
import com.example.orderservice.domain.SagaOutboxEntry;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SagaOutboxRepository extends JpaRepository<SagaOutboxEntry, UUID> {

    Optional<SagaOutboxEntry> findByCommandId(UUID commandId);

    List<SagaOutboxEntry> findByOrderIdAndStatus(UUID orderId, OutboxStatus status);

    List<SagaOutboxEntry> findByOrderIdInAndStatusIn(Collection<UUID> orderIds, Collection<OutboxStatus> statuses);

    List<SagaOutboxEntry> findByLegIdOrderByCreatedAtAsc(UUID legId);

    /** Scalar on purpose: loading the entity before the order lock would leave a stale copy in the persistence context. */
    @Query("select e.orderId from SagaOutboxEntry e where e.id = :id")
    Optional<UUID> findOrderIdById(@Param("id") UUID id);

    /** Ids only: the dispatcher re-reads each entry under the order lock before acting on it. */
    @Query("select e.id from SagaOutboxEntry e where e.status = :status and e.nextAttemptAt <= :now order by e.nextAttemptAt")
    List<UUID> findDueIds(@Param("status") OutboxStatus status, @Param("now") Instant now, Pageable pageable);
}
