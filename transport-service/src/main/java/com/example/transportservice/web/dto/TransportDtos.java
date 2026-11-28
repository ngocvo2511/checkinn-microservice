package com.example.transportservice.web.dto;

import com.example.transportservice.domain.DepartureStatus;
import com.example.transportservice.domain.RouteStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class TransportDtos {
    private TransportDtos() {}

    public record ProfileRequest(String displayName, String hotline) {}

    public record ProfileView(UUID operatorId, String displayName, String hotline) {}

    public record RouteRequest(UUID originCityId, UUID destinationCityId, String description) {}

    public record ActiveRequest(Boolean active) {}

    public record ReasonRequest(String reason) {}

    public record RouteView(UUID id, UUID operatorId, UUID originCityId, String originCityName, UUID destinationCityId,
                            String destinationCityName, String description, RouteStatus status, String rejectionReason,
                            boolean active, Instant createdAt, Instant updatedAt) {}

    public record VehicleRequest(String plateLabel, String layoutCode, Boolean active) {}

    public record VehicleView(UUID id, String plateLabel, String layoutCode, String layoutName, int capacity, boolean active) {}

    public record DepartureRequest(UUID routeId, UUID vehicleId, Instant departureAt, Instant arrivalAt, Long seatPrice) {}

    public record OperatorDepartureView(UUID id, UUID routeId, UUID vehicleId, String layoutCode, int seatCapacity,
                                        Instant departureAt, Instant arrivalAt, long seatPrice, String policyCode,
                                        DepartureStatus status, String cancelReason, int heldSeats, int soldSeats) {}

    public record DepartureSummary(UUID id, UUID routeId, String operatorName, UUID originCityId, String originCityName,
                                   UUID destinationCityId, String destinationCityName, Instant departureAt,
                                   Instant arrivalAt, long seatPrice, String currency, String layoutCode,
                                   String layoutName, int seatCapacity, int availableSeats, String policyCode) {}

    public record SeatView(String code, int deck, int row, int column, String status) {}

    public record SeatMapView(UUID departureId, String layoutCode, String layoutName, int decks, int rows, int columns,
                              List<SeatView> seats) {}

    public record LayoutView(String code, String name, int capacity, int decks, int rows, int columns,
                             List<SeatView> seats) {}
}
