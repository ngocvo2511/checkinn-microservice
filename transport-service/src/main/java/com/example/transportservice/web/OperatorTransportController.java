package com.example.transportservice.web;

import com.example.transportservice.security.Actor;
import com.example.transportservice.service.DepartureService;
import com.example.transportservice.service.RouteService;
import com.example.transportservice.service.SeatInventoryService;
import com.example.transportservice.service.VehicleService;
import com.example.transportservice.web.dto.TransportDtos.ActiveRequest;
import com.example.transportservice.web.dto.TransportDtos.DepartureRequest;
import com.example.transportservice.web.dto.TransportDtos.OperatorDepartureView;
import com.example.transportservice.web.dto.TransportDtos.ProfileRequest;
import com.example.transportservice.web.dto.TransportDtos.ProfileView;
import com.example.transportservice.web.dto.TransportDtos.ReasonRequest;
import com.example.transportservice.web.dto.TransportDtos.RouteRequest;
import com.example.transportservice.web.dto.TransportDtos.RouteView;
import com.example.transportservice.web.dto.TransportDtos.SeatMapView;
import com.example.transportservice.web.dto.TransportDtos.VehicleRequest;
import com.example.transportservice.web.dto.TransportDtos.VehicleView;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Ownership comes from the token subject; any operator or owner id in a request body is ignored. */
@RestController
@RequestMapping("/api/transport/operator")
@RequiredArgsConstructor
public class OperatorTransportController {

    private final RouteService routes;
    private final VehicleService vehicles;
    private final DepartureService departures;
    private final SeatInventoryService inventory;

    @GetMapping("/profile")
    public ProfileView profile(@AuthenticationPrincipal Jwt jwt) {
        return routes.profile(Actor.requireOperator(jwt));
    }

    @PutMapping("/profile")
    public ProfileView saveProfile(@AuthenticationPrincipal Jwt jwt, @RequestBody ProfileRequest request) {
        return routes.saveProfile(Actor.requireOperator(jwt), request);
    }

    @GetMapping("/routes")
    public List<RouteView> routes(@AuthenticationPrincipal Jwt jwt) {
        return routes.mine(Actor.requireOperator(jwt));
    }

    @PostMapping("/routes")
    @ResponseStatus(HttpStatus.CREATED)
    public RouteView createRoute(@AuthenticationPrincipal Jwt jwt, @RequestBody RouteRequest request) {
        return routes.create(Actor.requireOperator(jwt), request);
    }

    @GetMapping("/routes/{routeId}")
    public RouteView route(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID routeId) {
        return routes.preview(Actor.requireOperator(jwt), routeId);
    }

    @PutMapping("/routes/{routeId}")
    public RouteView updateRoute(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID routeId, @RequestBody RouteRequest request) {
        return routes.update(Actor.requireOperator(jwt), routeId, request);
    }

    @PutMapping("/routes/{routeId}/active")
    public RouteView setRouteActive(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID routeId, @RequestBody ActiveRequest request) {
        return routes.setActive(Actor.requireOperator(jwt), routeId, request == null ? null : request.active());
    }

    @PostMapping("/routes/{routeId}/submit")
    public RouteView submitRoute(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID routeId) {
        return routes.submit(Actor.requireOperator(jwt), routeId);
    }

    @GetMapping("/routes/{routeId}/departures")
    public List<OperatorDepartureView> routeDepartures(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID routeId) {
        return departures.forRoute(Actor.requireOperator(jwt), routeId);
    }

    @GetMapping("/vehicles")
    public List<VehicleView> vehicles(@AuthenticationPrincipal Jwt jwt) {
        return vehicles.mine(Actor.requireOperator(jwt));
    }

    @PostMapping("/vehicles")
    @ResponseStatus(HttpStatus.CREATED)
    public VehicleView createVehicle(@AuthenticationPrincipal Jwt jwt, @RequestBody VehicleRequest request) {
        return vehicles.create(Actor.requireOperator(jwt), request);
    }

    @PutMapping("/vehicles/{vehicleId}")
    public VehicleView updateVehicle(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID vehicleId, @RequestBody VehicleRequest request) {
        return vehicles.update(Actor.requireOperator(jwt), vehicleId, request);
    }

    @PostMapping("/departures")
    @ResponseStatus(HttpStatus.CREATED)
    public OperatorDepartureView createDeparture(@AuthenticationPrincipal Jwt jwt, @RequestBody DepartureRequest request) {
        return departures.create(Actor.requireOperator(jwt), request);
    }

    @GetMapping("/departures/{departureId}")
    public OperatorDepartureView departure(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID departureId) {
        return departures.preview(Actor.requireOperator(jwt), departureId);
    }

    @GetMapping("/departures/{departureId}/seats")
    public SeatMapView departureSeats(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID departureId) {
        return departures.previewSeatMap(Actor.requireOperator(jwt), departureId);
    }

    @PostMapping("/departures/{departureId}/cancel")
    public OperatorDepartureView cancelDeparture(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID departureId,
                                                 @RequestBody ReasonRequest request) {
        Actor actor = Actor.requireOperator(jwt);
        inventory.cancelDeparture(actor, departureId, request == null ? null : request.reason());
        return departures.preview(actor, departureId);
    }
}
