package com.example.orderservice.repository;

import com.example.orderservice.domain.LegType;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderState;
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

public interface OrderLegRepository extends JpaRepository<OrderLeg, UUID> {

    /** Call only while holding the order lock; ordering by id keeps concurrent lockers from deadlocking. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from OrderLeg l where l.orderId = :orderId order by l.id")
    List<OrderLeg> findByOrderIdForUpdate(@Param("orderId") UUID orderId);

    List<OrderLeg> findByOrderIdOrderByCreatedAtAsc(UUID orderId);

    List<OrderLeg> findByOrderIdIn(Collection<UUID> orderIds);

    /** Reads only the id, so the leg is not loaded into the persistence context before the order lock is taken. */
    @Query("select l.orderId from OrderLeg l where l.id = :id")
    Optional<UUID> findOrderIdById(@Param("id") UUID id);

    Optional<OrderLeg> findByIdAndOrderId(UUID id, UUID orderId);

    /** Provider references are only unique within one provider. */
    Optional<OrderLeg> findByLegTypeAndLegRef(LegType legType, String legRef);

    @Query("select l.orderId from OrderLeg l where l.legType = :legType and l.legRef = :legRef")
    List<UUID> findOrderIdsByLegTypeAndLegRef(@Param("legType") LegType legType, @Param("legRef") String legRef);

    /**
     * Confirmed legs of a settled order whose service has started and that are not completed yet; hotel legs are
     * completed by check-out instead.
     */
    @Query("""
            select l.id from OrderLeg l, TravelOrder o
            where o.id = l.orderId and l.legType in :legTypes and l.state = com.example.orderservice.domain.LegState.CONFIRMED
              and l.completedAt is null and l.serviceStartsAt <= :now and o.state in :orderStates
            order by l.serviceStartsAt
            """)
    List<UUID> findDueForCompletion(@Param("legTypes") Collection<LegType> legTypes,
                                    @Param("orderStates") Collection<OrderState> orderStates,
                                    @Param("now") Instant now, Pageable pageable);

    /** Confirmed legs of a settled order starting in {@code (from, until]} whose reminder was not handled yet. */
    @Query("""
            select l.id from OrderLeg l, TravelOrder o
            where o.id = l.orderId and l.state = com.example.orderservice.domain.LegState.CONFIRMED
              and l.reminderQueuedAt is null and l.serviceStartsAt > :from and l.serviceStartsAt <= :until
              and o.state in :orderStates
            order by l.serviceStartsAt
            """)
    List<UUID> findDueForReminder(@Param("orderStates") Collection<OrderState> orderStates,
                                  @Param("from") Instant from, @Param("until") Instant until, Pageable pageable);

    /**
     * Locks the leg and its order in one statement without waiting. The saga locks the order before the legs, and the
     * reminder's outbox insert needs a key-share lock on the order for its foreign key, so waiting for either row
     * could deadlock with a saga transaction. A leg or order someone else holds is left for the next run.
     */
    @Query(value = """
            select l.* from order_legs l join orders o on o.id = l.order_id
            where l.id = :id and l.state = 'CONFIRMED' and l.reminder_queued_at is null
              and l.service_starts_at > :from and l.service_starts_at <= :until
              and o.state in ('CONFIRMED', 'PARTIALLY_CONFIRMED')
            for update of l, o skip locked
            """, nativeQuery = true)
    Optional<OrderLeg> claimForReminder(@Param("id") UUID id, @Param("from") Instant from, @Param("until") Instant until);

    /** Trip items that are legs of a non-final order, for the "item already in an active order" rule. */
    @Query("""
            select l.tripItemId from OrderLeg l, TravelOrder o
            where o.id = l.orderId and l.tripItemId in :itemIds and o.state not in :finalStates
              and l.state not in (com.example.orderservice.domain.LegState.DROPPED,
                                  com.example.orderservice.domain.LegState.CANCELLED,
                                  com.example.orderservice.domain.LegState.CONFIRM_FAILED)
            """)
    List<UUID> findTripItemsInActiveOrders(@Param("itemIds") Collection<UUID> itemIds,
                                           @Param("finalStates") Collection<OrderState> finalStates);
}
