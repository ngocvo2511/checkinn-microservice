package com.example.transportservice.repository;

import com.example.transportservice.domain.OperatorProfile;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface OperatorProfileRepository extends JpaRepository<OperatorProfile, UUID> {
}
