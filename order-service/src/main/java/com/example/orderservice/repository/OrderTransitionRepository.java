package com.example.orderservice.repository;

import com.example.orderservice.domain.OrderTransition;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface OrderTransitionRepository extends JpaRepository<OrderTransition, Long> {

    List<OrderTransition> findByOrderIdOrderByIdDesc(UUID orderId, Pageable pageable);

    @Query("select distinct t.orderId from OrderTransition t where t.orderId in :orderIds and t.reason = :reason")
    List<UUID> findOrderIdsWithReason(@Param("orderIds") Collection<UUID> orderIds, @Param("reason") String reason);
}
