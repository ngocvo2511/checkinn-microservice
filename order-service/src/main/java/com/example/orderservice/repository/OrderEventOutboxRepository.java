package com.example.orderservice.repository;

import com.example.orderservice.domain.EventOutboxStatus;
import com.example.orderservice.domain.OrderEventOutboxEntry;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OrderEventOutboxRepository extends JpaRepository<OrderEventOutboxEntry, UUID> {

    List<OrderEventOutboxEntry> findByStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAsc(
            EventOutboxStatus status, Instant now, Pageable pageable);
}
