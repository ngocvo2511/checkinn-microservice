package com.example.orderservice.repository;

import com.example.orderservice.domain.OrderTransition;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface OrderTransitionRepository extends JpaRepository<OrderTransition, Long> {

    List<OrderTransition> findByOrderIdOrderByIdDesc(UUID orderId, Pageable pageable);
}
