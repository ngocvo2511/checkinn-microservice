package com.example.transportservice.service;

import com.example.transportservice.domain.Vehicle;
import com.example.transportservice.layout.SeatLayout;
import com.example.transportservice.layout.SeatLayoutCatalog;
import com.example.transportservice.repository.VehicleRepository;
import com.example.transportservice.security.Actor;
import com.example.transportservice.web.ApiException;
import com.example.transportservice.web.dto.TransportDtos.VehicleRequest;
import com.example.transportservice.web.dto.TransportDtos.VehicleView;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class VehicleService {

    private final VehicleRepository vehicles;
    private final SeatLayoutCatalog layouts;
    private final Clock clock;

    @Transactional
    public VehicleView create(Actor actor, VehicleRequest request) {
        String plate = plate(request);
        SeatLayout layout = layout(request.layoutCode());
        if (vehicles.existsByOperatorIdAndPlateLabelIgnoreCase(actor.id(), plate))
            throw ApiException.conflict("VEHICLE_EXISTS", "A vehicle with this plate already exists");
        Instant now = Instant.now(clock);
        Vehicle vehicle = new Vehicle();
        vehicle.setId(UUID.randomUUID());
        vehicle.setOperatorId(actor.id());
        vehicle.setPlateLabel(plate);
        vehicle.setLayoutCode(layout.code());
        vehicle.setActive(request.active() == null || request.active());
        vehicle.setCreatedAt(now);
        vehicle.setUpdatedAt(now);
        return view(vehicles.save(vehicle));
    }

    /** The layout is fixed once created, so departures that copied it can never disagree with the vehicle. */
    @Transactional
    public VehicleView update(Actor actor, UUID vehicleId, VehicleRequest request) {
        Vehicle vehicle = vehicles.findForUpdate(vehicleId).orElseThrow(ApiException::notFound);
        actor.requireOwnerOrAdmin(vehicle.getOperatorId());
        if (request == null) throw ApiException.badRequest("Request body is required");
        if (request.layoutCode() != null && !request.layoutCode().equals(vehicle.getLayoutCode()))
            throw ApiException.invalid("layoutCode", "The seat layout of a vehicle cannot be changed");
        if (request.plateLabel() != null) {
            String plate = plate(request);
            if (!plate.equalsIgnoreCase(vehicle.getPlateLabel())
                    && vehicles.existsByOperatorIdAndPlateLabelIgnoreCase(vehicle.getOperatorId(), plate))
                throw ApiException.conflict("VEHICLE_EXISTS", "A vehicle with this plate already exists");
            vehicle.setPlateLabel(plate);
        }
        if (request.active() != null) vehicle.setActive(request.active());
        vehicle.setUpdatedAt(Instant.now(clock));
        return view(vehicle);
    }

    @Transactional(readOnly = true)
    public List<VehicleView> mine(Actor actor) {
        return vehicles.findByOperatorIdOrderByCreatedAtDesc(actor.id()).stream().map(this::view).toList();
    }

    private String plate(VehicleRequest request) {
        return Text.required(request == null ? null : request.plateLabel(), "plateLabel", 30).toUpperCase(Locale.ROOT);
    }

    private SeatLayout layout(String code) {
        return layouts.find(code).orElseThrow(() -> ApiException.invalid("layoutCode", "Unknown seat layout"));
    }

    VehicleView view(Vehicle v) {
        SeatLayout layout = layouts.require(v.getLayoutCode());
        return new VehicleView(v.getId(), v.getPlateLabel(), v.getLayoutCode(), layout.name(), layout.capacity(), v.isActive());
    }
}
