package com.example.orderservice.repository;

import com.example.orderservice.domain.OrderTransition;
import com.example.orderservice.domain.TransitionEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderTransitionRepository extends JpaRepository<OrderTransition, Long> {

    List<OrderTransition> findByOrderIdOrderByIdDesc(UUID orderId, Pageable pageable);

    Optional<OrderTransition> findFirstByOrderIdAndEntityAndToStateInOrderByIdAsc(UUID orderId, TransitionEntity entity,
                                                                                 Collection<String> toStates);

    List<OrderTransition> findByOrderIdInAndReasonIn(Collection<UUID> orderIds, Collection<String> reasons);
}
