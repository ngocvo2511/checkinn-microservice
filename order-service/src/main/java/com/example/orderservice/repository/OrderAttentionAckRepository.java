package com.example.orderservice.repository;

import com.example.orderservice.domain.OrderAttentionAck;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface OrderAttentionAckRepository extends JpaRepository<OrderAttentionAck, UUID> {

    List<OrderAttentionAck> findByOrderIdIn(Collection<UUID> orderIds);
}
