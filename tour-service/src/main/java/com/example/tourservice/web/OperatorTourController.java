package com.example.tourservice.web;

import com.example.tourservice.security.Actor;
import com.example.tourservice.service.SlotInventoryService;
import com.example.tourservice.service.TourCatalogService;
import com.example.tourservice.web.dto.TourDtos.ActiveRequest;
import com.example.tourservice.web.dto.TourDtos.DepartureRequest;
import com.example.tourservice.web.dto.TourDtos.OperatorDepartureView;
import com.example.tourservice.web.dto.TourDtos.ProfileRequest;
import com.example.tourservice.web.dto.TourDtos.ProfileView;
import com.example.tourservice.web.dto.TourDtos.ReasonRequest;
import com.example.tourservice.web.dto.TourDtos.TourRequest;
import com.example.tourservice.web.dto.TourDtos.TourView;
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
@RequestMapping("/api/tours/operator")
@RequiredArgsConstructor
public class OperatorTourController {

    private final TourCatalogService catalog;
    private final SlotInventoryService inventory;

    @GetMapping("/profile")
    public ProfileView profile(@AuthenticationPrincipal Jwt jwt) {
        return catalog.profile(Actor.requireOperator(jwt));
    }

    @PutMapping("/profile")
    public ProfileView saveProfile(@AuthenticationPrincipal Jwt jwt, @RequestBody ProfileRequest request) {
        return catalog.saveProfile(Actor.requireOperator(jwt), request);
    }

    @GetMapping("/tours")
    public List<TourView> tours(@AuthenticationPrincipal Jwt jwt) {
        return catalog.mine(Actor.requireOperator(jwt));
    }

    @PostMapping("/tours")
    @ResponseStatus(HttpStatus.CREATED)
    public TourView create(@AuthenticationPrincipal Jwt jwt, @RequestBody TourRequest request) {
        return catalog.create(Actor.requireOperator(jwt), request);
    }

    @GetMapping("/tours/{tourId}")
    public TourView tour(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tourId) {
        return catalog.preview(Actor.requireOperator(jwt), tourId);
    }

    @PutMapping("/tours/{tourId}")
    public TourView update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tourId, @RequestBody TourRequest request) {
        return catalog.update(Actor.requireOperator(jwt), tourId, request);
    }

    @PutMapping("/tours/{tourId}/active")
    public TourView setActive(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tourId, @RequestBody ActiveRequest request) {
        return catalog.setActive(Actor.requireOperator(jwt), tourId, request == null ? null : request.active());
    }

    @PostMapping("/tours/{tourId}/submit")
    public TourView submit(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tourId) {
        return catalog.submit(Actor.requireOperator(jwt), tourId);
    }

    @GetMapping("/tours/{tourId}/departures")
    public List<OperatorDepartureView> departures(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tourId) {
        return catalog.departures(Actor.requireOperator(jwt), tourId);
    }

    @PostMapping("/departures")
    @ResponseStatus(HttpStatus.CREATED)
    public OperatorDepartureView createDeparture(@AuthenticationPrincipal Jwt jwt, @RequestBody DepartureRequest request) {
        return catalog.createDeparture(Actor.requireOperator(jwt), request);
    }

    @GetMapping("/departures/{departureId}")
    public OperatorDepartureView departure(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID departureId) {
        return catalog.departure(Actor.requireOperator(jwt), departureId);
    }

    @PostMapping("/departures/{departureId}/cancel")
    public OperatorDepartureView cancelDeparture(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID departureId,
                                                 @RequestBody ReasonRequest request) {
        Actor actor = Actor.requireOperator(jwt);
        inventory.cancelDeparture(actor, departureId, request == null ? null : request.reason());
        return catalog.departure(actor, departureId);
    }
}
