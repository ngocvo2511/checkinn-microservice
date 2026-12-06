package com.example.orderservice.repository;

import com.example.orderservice.domain.LoyaltyCommandKind;
import com.example.orderservice.domain.LoyaltyCommandStatus;
import com.example.orderservice.domain.OrderLoyaltyCommand;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderLoyaltyCommandRepository extends JpaRepository<OrderLoyaltyCommand, UUID> {

    Optional<OrderLoyaltyCommand> findByCommandId(UUID commandId);

    List<OrderLoyaltyCommand> findByOrderIdOrderByCreatedAtAsc(UUID orderId);

    Optional<OrderLoyaltyCommand> findByLegIdAndKind(UUID legId, LoyaltyCommandKind kind);

    List<OrderLoyaltyCommand> findByOrderIdAndStatus(UUID orderId, LoyaltyCommandStatus status);

    List<OrderLoyaltyCommand> findByOrderIdInAndStatusIn(Collection<UUID> orderIds, Collection<LoyaltyCommandStatus> statuses);

    /** Reads only the order id, so the command is not loaded into the persistence context before the order lock. */
    @Query("select c.orderId from OrderLoyaltyCommand c where c.id = :id")
    Optional<UUID> findOrderIdById(@Param("id") UUID id);

    @Query("select c.id from OrderLoyaltyCommand c where c.status = :status and c.nextAttemptAt <= :now order by c.nextAttemptAt")
    List<UUID> findDueIds(@Param("status") LoyaltyCommandStatus status, @Param("now") Instant now, Pageable pageable);
}
