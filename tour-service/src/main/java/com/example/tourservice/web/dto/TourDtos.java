package com.example.tourservice.web.dto;

import com.example.tourservice.domain.TourDepartureStatus;
import com.example.tourservice.domain.TourStatus;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class TourDtos {
    private TourDtos() {}

    public record ProfileRequest(String displayName, String hotline) {}

    public record ProfileView(UUID operatorId, String displayName, String hotline) {}

    public record ActiveRequest(Boolean active) {}

    public record ReasonRequest(String reason) {}

    public record TourRequest(String title, String description, UUID destinationCityId, Integer durationDays,
                              List<String> includedItems, List<String> excludedItems, List<UUID> placeIds,
                              List<String> imageUrls, String policyCode) {}

    public record TourView(UUID id, UUID operatorId, String title, String description, UUID destinationCityId,
                           String destinationCityName, int durationDays, List<String> includedItems,
                           List<String> excludedItems, List<UUID> placeIds, List<String> imageUrls, String policyCode,
                           TourStatus status, String rejectionReason, boolean active, Instant createdAt, Instant updatedAt) {}

    public record DepartureRequest(UUID tourId, LocalDate startDate, LocalDate cutoffDate, Long price, Integer capacity,
                                   Integer minGroupSize) {}

    public record OperatorDepartureView(UUID id, UUID tourId, LocalDate startDate, LocalDate cutoffDate, long price,
                                        int capacity, int minGroupSize, int heldSlots, int bookedSlots,
                                        TourDepartureStatus status, String cancelReason) {}

    public record PublicDeparture(UUID id, LocalDate startDate, LocalDate cutoffDate, long price, String currency,
                                  int capacity, int availableSlots, int minGroupSize, boolean guaranteed) {}

    public record TourDepartureListing(UUID departureId, UUID tourId, String title, String operatorName, LocalDate startDate,
                                       int durationDays, long price, String currency, int remainingSeats,
                                       List<String> imageUrls) {}

    public record TourSummary(UUID id, String title, String operatorName, UUID destinationCityId, String destinationCityName,
                              int durationDays, String coverImageUrl, long priceFrom, String currency,
                              List<LocalDate> nextStartDates) {}

    public record PublicTour(UUID id, String title, String description, String operatorName, UUID destinationCityId,
                             String destinationCityName, int durationDays, List<String> includedItems,
                             List<String> excludedItems, List<UUID> placeIds, List<String> imageUrls, String policyCode,
                             List<PublicDeparture> departures) {}
}
