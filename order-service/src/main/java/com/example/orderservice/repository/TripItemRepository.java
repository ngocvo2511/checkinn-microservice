package com.example.orderservice.repository;

import com.example.orderservice.domain.TripItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TripItemRepository extends JpaRepository<TripItem, UUID> {

    List<TripItem> findByTripIdOrderBySortOrderAsc(UUID tripId);

    List<TripItem> findByTripDayIdOrderBySortOrderAsc(UUID tripDayId);

    Optional<TripItem> findByIdAndTripId(UUID id, UUID tripId);
}
