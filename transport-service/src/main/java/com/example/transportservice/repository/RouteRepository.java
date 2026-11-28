package com.example.transportservice.repository;

import com.example.transportservice.domain.Route;
import com.example.transportservice.domain.RouteStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RouteRepository extends JpaRepository<Route, UUID> {
    List<Route> findByOperatorIdOrderByCreatedAtDesc(UUID operatorId);

    Page<Route> findByStatusOrderByUpdatedAtAsc(RouteStatus status, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Route r where r.id = :id")
    Optional<Route> findForUpdate(UUID id);
}
