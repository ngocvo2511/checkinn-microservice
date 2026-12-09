package com.example.orderservice.trip.dto;

import com.example.orderservice.domain.TripItemType;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class TripDtos {

    private TripDtos() {
    }

    public record TripRequest(String title, String destination, LocalDate startDate, LocalDate endDate, Long version) {}

    public record TripItemInput(String type, String title, String note, Boolean required, JsonNode selection) {}

    public record TripItemUpdate(Long version, String type, UUID dayId, String title, String note, Boolean required,
                                 JsonNode selection) {}

    public record ReorderRequest(List<UUID> itemIds) {}

    public record TripSummary(UUID id, String title, String destination, LocalDate startDate, LocalDate endDate,
                              int dayCount, int itemCount, int sellableItemCount, Instant createdAt, Instant updatedAt) {}

    public record TripDetail(UUID id, String title, String destination, LocalDate startDate, LocalDate endDate,
                             int dayCount, int itemCount, int sellableItemCount, Instant createdAt, Instant updatedAt,
                             Long version, List<TripDayView> days) {}

    public record TripDayView(UUID id, int dayIndex, LocalDate date, List<TripItemView> items) {}

    public record TripItemView(UUID id, UUID dayId, TripItemType type, int sortOrder, String title, String note,
                               Boolean required, JsonNode selection, JsonNode display, UUID activeOrderId, Long version,
                               Instant createdAt, Instant updatedAt) {}
}
