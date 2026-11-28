package com.example.tourservice.repository;

import com.example.tourservice.domain.TourDeparture;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface TourDepartureRepository extends JpaRepository<TourDeparture, UUID> {
    List<TourDeparture> findByTourIdOrderByStartDateAsc(UUID tourId);

    boolean existsByTourIdAndStartDate(UUID tourId, LocalDate startDate);
}
