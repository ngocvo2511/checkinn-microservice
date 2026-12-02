package com.example.transportservice.service;

import com.example.transportservice.domain.Departure;
import com.example.transportservice.domain.DepartureStatus;
import com.example.transportservice.domain.Route;
import com.example.transportservice.domain.RouteStatus;
import com.example.transportservice.domain.Vehicle;
import com.example.transportservice.layout.SeatLayout;
import com.example.transportservice.layout.SeatLayoutCatalog;
import com.example.transportservice.repository.DepartureRepository;
import com.example.transportservice.repository.RouteRepository;
import com.example.transportservice.repository.SeatQueries;
import com.example.transportservice.repository.VehicleRepository;
import com.example.transportservice.security.Actor;
import com.example.transportservice.web.ApiException;
import com.example.transportservice.web.dto.TransportDtos.DepartureRequest;
import com.example.transportservice.web.dto.TransportDtos.OperatorDepartureView;
import com.example.transportservice.web.dto.TransportDtos.SeatMapView;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class DepartureService {

    static final long MAX_SEAT_PRICE = 100_000_000L;
    private static final Duration MAX_TRIP = Duration.ofHours(72);

    private final DepartureRepository departures;
    private final RouteRepository routes;
    private final VehicleRepository vehicles;
    private final SeatLayoutCatalog layouts;
    private final SeatQueries seats;
    private final Clock clock;

    @Transactional
    public OperatorDepartureView create(Actor actor, DepartureRequest request) {
        if (request == null || request.routeId() == null) throw ApiException.invalid("routeId", "routeId is required");
        if (request.vehicleId() == null) throw ApiException.invalid("vehicleId", "vehicleId is required");
        if (request.departureAt() == null) throw ApiException.invalid("departureAt", "departureAt is required");
        if (request.arrivalAt() == null) throw ApiException.invalid("arrivalAt", "arrivalAt is required");
        Instant now = Instant.now(clock);
        if (!request.departureAt().isAfter(now)) throw ApiException.invalid("departureAt", "Departure must be in the future");
        if (!request.arrivalAt().isAfter(request.departureAt())) throw ApiException.invalid("arrivalAt", "Arrival must be after departure");
        if (Duration.between(request.departureAt(), request.arrivalAt()).compareTo(MAX_TRIP) > 0)
            throw ApiException.invalid("arrivalAt", "A departure cannot last more than 72 hours");
        if (request.seatPrice() == null || request.seatPrice() <= 0 || request.seatPrice() > MAX_SEAT_PRICE)
            throw ApiException.invalid("seatPrice", "seatPrice must be a positive VND amount");

        Route route = routes.findById(request.routeId()).orElseThrow(ApiException::notFound);
        actor.requireOwnerOrAdmin(route.getOperatorId());
        if (route.getStatus() != RouteStatus.APPROVED)
            throw ApiException.conflict("ROUTE_NOT_APPROVED", "Departures can only be added to approved routes");
        if (!route.isActive()) throw ApiException.conflict("ROUTE_INACTIVE", "Departures cannot be added to an inactive route");
        // Locking the vehicle serializes concurrent departure creation, so the overlap check cannot race.
        Vehicle vehicle = vehicles.findForUpdate(request.vehicleId()).orElseThrow(ApiException::notFound);
        if (!vehicle.getOperatorId().equals(route.getOperatorId()))
            throw ApiException.invalid("vehicleId", "The vehicle must belong to the route operator");
        if (!vehicle.isActive()) throw ApiException.conflict("VEHICLE_INACTIVE", "The vehicle is inactive");
        if (departures.vehicleBusy(vehicle.getId(), request.departureAt(), request.arrivalAt()))
            throw ApiException.conflict("VEHICLE_BUSY", "The vehicle already has a departure in this time window");

        SeatLayout layout = layouts.require(vehicle.getLayoutCode());
        CancellationPolicy policy = CancellationPolicy.current();
        Departure departure = new Departure();
        departure.setId(UUID.randomUUID());
        departure.setRouteId(route.getId());
        departure.setVehicleId(vehicle.getId());
        departure.setOperatorId(route.getOperatorId());
        departure.setLayoutCode(layout.code());
        departure.setSeatCapacity(layout.capacity());
        departure.setDepartureAt(request.departureAt());
        departure.setArrivalAt(request.arrivalAt());
        departure.setSeatPrice(request.seatPrice());
        departure.setPolicyCode(policy.code());
        departure.setPolicyVersion(policy.version());
        departure.setStatus(DepartureStatus.SCHEDULED);
        departure.setCreatedAt(now);
        departure.setUpdatedAt(now);
        return view(departures.saveAndFlush(departure), now);
    }

    @Transactional(readOnly = true)
    public List<OperatorDepartureView> forRoute(Actor actor, UUID routeId) {
        Route route = routes.findById(routeId).orElseThrow(ApiException::notFound);
        actor.requireOwnerOrAdmin(route.getOperatorId());
        Instant now = Instant.now(clock);
        return departures.findByRouteIdOrderByDepartureAtAsc(routeId).stream().map(d -> view(d, now)).toList();
    }

    @Transactional(readOnly = true)
    public OperatorDepartureView preview(Actor actor, UUID departureId) {
        Departure departure = owned(actor, departureId);
        return view(departure, Instant.now(clock));
    }

    @Transactional(readOnly = true)
    public SeatMapView previewSeatMap(Actor actor, UUID departureId) {
        Departure departure = owned(actor, departureId);
        return SeatMaps.of(departure, layouts.require(departure.getLayoutCode()),
                seats.activeSeats(departureId, Instant.now(clock)), false);
    }

    private Departure owned(Actor actor, UUID departureId) {
        Departure departure = departures.findById(departureId).orElseThrow(ApiException::notFound);
        actor.requireOwnerOrAdmin(departure.getOperatorId());
        return departure;
    }

    private OperatorDepartureView view(Departure d, Instant now) {
        var counts = seats.counts(d.getId(), now);
        return new OperatorDepartureView(d.getId(), d.getRouteId(), d.getVehicleId(), d.getLayoutCode(), d.getSeatCapacity(),
                d.getDepartureAt(), d.getArrivalAt(), d.getSeatPrice(), d.getPolicyCode(), d.getStatus(), d.getCancelReason(),
                counts.held(), counts.sold());
    }
}
