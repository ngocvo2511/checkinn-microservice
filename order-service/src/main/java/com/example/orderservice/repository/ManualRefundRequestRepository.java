package com.example.orderservice.repository;

import com.example.orderservice.domain.ManualRefundRequest;
import com.example.orderservice.domain.ManualRefundState;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface ManualRefundRequestRepository extends JpaRepository<ManualRefundRequest, UUID> {

    Optional<ManualRefundRequest> findByCommandId(UUID commandId);

    Page<ManualRefundRequest> findByStateOrderByCreatedAtAsc(ManualRefundState state, Pageable pageable);
}
