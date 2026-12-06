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

    /**
     * Payment deadline passed, a HOLDING order whose holds have not all answered by its holding deadline, or an order
     * waiting for a replacement that holds nothing (so it has no hold-based expiry) past that deadline. Orders with a
     * captured payment under review are excluded so they cannot crowd the batch while they wait for an admin.
     */
    @Query("""
            select o.id from TravelOrder o
            where o.state in :states
              and (o.expiresAt <= :now
                   or (o.state = com.example.orderservice.domain.OrderState.HOLDING and o.holdingDeadline <= :now)
                   or (o.state = com.example.orderservice.domain.OrderState.NEEDS_REPLACEMENT
                       and o.expiresAt is null and o.holdingDeadline <= :now))
              and not exists (select p.id from OrderPayment p
                              where p.orderId = o.id
                                and p.state = com.example.orderservice.domain.PaymentState.REVIEW_REQUIRED
                                and p.responseCode = '00' and p.transactionStatus = '00')
            order by o.updatedAt
            """)
    List<UUID> findExpiredIds(@Param("states") Collection<OrderState> states, @Param("now") Instant now, Pageable pageable);

    /**
     * A4 (api-contract 5, "A4 reasons"): one branch per AttentionReason, kept in step with AttentionCauses. Causes
     * with no other admin action are listed only while their transition is newer than every A9 acknowledgement.
     */
    String ATTENTION_WHERE = """
            where (o.needsReview = true and o.state in (com.example.orderservice.domain.OrderState.COMPENSATING,
                                                       com.example.orderservice.domain.OrderState.PAID,
                                                       com.example.orderservice.domain.OrderState.CONFIRMING))
               or (o.needsReview = true and exists (select t.id from OrderTransition t where t.orderId = o.id
                          and t.reason = 'PROVIDER_CANCELLED_WHILE_CONFIRMING'
                          and not exists (select a.id from OrderAttentionAck a where a.orderId = o.id
                                          and a.acknowledgedAt >= t.occurredAt)))
               or (o.state in (com.example.orderservice.domain.OrderState.CONFIRMED,
                               com.example.orderservice.domain.OrderState.PARTIALLY_CONFIRMED)
                   and (exists (select e.id from SagaOutboxEntry e where e.orderId = o.id
                                and e.step = com.example.orderservice.domain.SagaStep.CANCEL
                                and (e.status = com.example.orderservice.domain.OutboxStatus.REVIEW_REQUIRED
                                     or (e.status = com.example.orderservice.domain.OutboxStatus.PENDING
                                         and e.attempts >= :maxAttempts)))
                        or exists (select l.id from OrderLeg l where l.orderId = o.id
                                   and l.state = com.example.orderservice.domain.LegState.CONFIRMED
                                   and (l.serviceStartsAt is null or l.serviceStartsAt > :now)
                                   and exists (select t.id from OrderTransition t where t.legId = l.id
                                               and t.reason = 'GUEST_CANCEL_REFUSED'
                                               and not exists (select a.id from OrderAttentionAck a where a.orderId = o.id
                                                               and a.acknowledgedAt >= t.occurredAt)))))
               or exists (select r.id from Refund r where r.orderId = o.id
                          and r.state in (com.example.orderservice.domain.RefundState.FAILED,
                                          com.example.orderservice.domain.RefundState.REVIEW_REQUIRED))
               or exists (select p.id from OrderPayment p where p.orderId = o.id
                          and p.state = com.example.orderservice.domain.PaymentState.REVIEW_REQUIRED)
               or exists (select c.id from OrderLoyaltyCommand c where c.orderId = o.id
                          and c.status = com.example.orderservice.domain.LoyaltyCommandStatus.REVIEW_REQUIRED)
            """;

    @Query(value = "select o.id from TravelOrder o " + ATTENTION_WHERE + " order by o.updatedAt, o.id",
            countQuery = "select count(o) from TravelOrder o " + ATTENTION_WHERE)
    Page<UUID> findAttentionIds(@Param("now") Instant now, @Param("maxAttempts") int maxAttempts, Pageable pageable);
}
