package com.example.orderservice.repository;

import com.example.orderservice.domain.OrderPayment;
import com.example.orderservice.domain.PaymentState;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderPaymentRepository extends JpaRepository<OrderPayment, UUID> {

    /** Call only after the order lock. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from OrderPayment p where p.orderId = :orderId order by p.id")
    List<OrderPayment> findByOrderIdForUpdate(@Param("orderId") UUID orderId);

    Optional<OrderPayment> findByTxnRef(String txnRef);

    /** Scalar on purpose: callbacks lock the order before loading any payment row. */
    @Query("select p.orderId from OrderPayment p where p.txnRef = :txnRef")
    Optional<UUID> findOrderIdByTxnRef(@Param("txnRef") String txnRef);

    Optional<OrderPayment> findByProviderTransactionNoAndState(String providerTransactionNo, PaymentState state);

    Optional<OrderPayment> findByOrderIdAndState(UUID orderId, PaymentState state);

    List<OrderPayment> findByOrderIdOrderByCreatedAtDesc(UUID orderId);

    List<OrderPayment> findByOrderIdInAndState(Collection<UUID> orderIds, PaymentState state);
}
