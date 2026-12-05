package com.example.orderservice.repository;

import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderState;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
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

public interface OrderRepository extends JpaRepository<Order, UUID> {

    /** First lock of every mutation (design D5): order, then its legs, then payment/allocation/refund rows. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from TravelOrder o where o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") UUID id);

    Optional<Order> findByOwnerUserIdAndIdempotencyKey(UUID ownerUserId, String idempotencyKey);

    Page<Order> findByOwnerUserIdOrderByCreatedAtDesc(UUID ownerUserId, Pageable pageable);

    Page<Order> findByOwnerUserIdAndStateInOrderByCreatedAtDesc(UUID ownerUserId, Collection<OrderState> states, Pageable pageable);

    @Query("select o.id from TravelOrder o where o.state in :states and o.expiresAt <= :now order by o.expiresAt")
    List<UUID> findExpiredIds(@Param("states") Collection<OrderState> states, @Param("now") Instant now, Pageable pageable);
}
