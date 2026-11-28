package com.example.tourservice.repository;

import com.example.tourservice.domain.OperatorProfile;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface OperatorProfileRepository extends JpaRepository<OperatorProfile, UUID> {
}
