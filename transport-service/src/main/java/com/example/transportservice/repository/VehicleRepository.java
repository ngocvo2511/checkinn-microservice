package com.example.transportservice.repository;

import com.example.transportservice.domain.Vehicle;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface VehicleRepository extends JpaRepository<Vehicle, UUID> {
    List<Vehicle> findByOperatorIdOrderByCreatedAtDesc(UUID operatorId);

    boolean existsByOperatorIdAndPlateLabelIgnoreCase(UUID operatorId, String plateLabel);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from Vehicle v where v.id = :id")
    Optional<Vehicle> findForUpdate(UUID id);
}
