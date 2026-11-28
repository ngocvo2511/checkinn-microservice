package com.example.tourservice.repository;

import com.example.tourservice.domain.Tour;
import com.example.tourservice.domain.TourStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TourRepository extends JpaRepository<Tour, UUID> {
    List<Tour> findByOperatorIdOrderByCreatedAtDesc(UUID operatorId);

    Page<Tour> findByStatusOrderByUpdatedAtAsc(TourStatus status, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Tour t where t.id = :id")
    Optional<Tour> findForUpdate(UUID id);
}
