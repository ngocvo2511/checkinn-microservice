package com.example.transportservice.service;

import com.example.transportservice.client.CityClient;
import com.example.transportservice.domain.OperatorProfile;
import com.example.transportservice.domain.Route;
import com.example.transportservice.domain.RouteStatus;
import com.example.transportservice.repository.OperatorProfileRepository;
import com.example.transportservice.repository.RouteRepository;
import com.example.transportservice.security.Actor;
import com.example.transportservice.web.ApiException;
import com.example.transportservice.web.dto.PageResponse;
import com.example.transportservice.web.dto.TransportDtos.ProfileRequest;
import com.example.transportservice.web.dto.TransportDtos.ProfileView;
import com.example.transportservice.web.dto.TransportDtos.RouteRequest;
import com.example.transportservice.web.dto.TransportDtos.RouteView;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class RouteService {

    private final RouteRepository routes;
    private final OperatorProfileRepository profiles;
    private final CityClient cities;
    private final Clock clock;

    @Transactional(readOnly = true)
    public ProfileView profile(Actor actor) {
        return profiles.findById(actor.id()).map(RouteService::view).orElseThrow(ApiException::notFound);
    }

    @Transactional
    public ProfileView saveProfile(Actor actor, ProfileRequest request) {
        String name = Text.required(request == null ? null : request.displayName(), "displayName", 120);
        String hotline = Text.optional(request.hotline(), "hotline", 30);
        Instant now = Instant.now(clock);
        OperatorProfile profile = profiles.findById(actor.id()).orElseGet(() -> {
            OperatorProfile created = new OperatorProfile();
            created.setOperatorId(actor.id());
            created.setCreatedAt(now);
            return created;
        });
        profile.setDisplayName(name);
        profile.setHotline(hotline);
        profile.setUpdatedAt(now);
        return view(profiles.save(profile));
    }

    @Transactional
    public RouteView create(Actor actor, RouteRequest request) {
        Route route = new Route();
        route.setId(UUID.randomUUID());
        route.setOperatorId(actor.id());
        route.setStatus(RouteStatus.DRAFT);
        route.setActive(true);
        route.setCreatedAt(Instant.now(clock));
        apply(route, request);
        return view(routes.save(route));
    }

    @Transactional
    public RouteView update(Actor actor, UUID routeId, RouteRequest request) {
        Route route = owned(actor, routeId);
        if (!route.editable()) throw ApiException.conflict("ROUTE_NOT_EDITABLE", "Only draft or rejected routes can be edited");
        apply(route, request);
        route.setStatus(RouteStatus.DRAFT);
        route.setRejectionReason(null);
        return view(route);
    }

    @Transactional
    public RouteView setActive(Actor actor, UUID routeId, Boolean active) {
        if (active == null) throw ApiException.invalid("active", "active is required");
        Route route = owned(actor, routeId);
        route.setActive(active);
        route.setUpdatedAt(Instant.now(clock));
        return view(route);
    }

    @Transactional
    public RouteView submit(Actor actor, UUID routeId) {
        Route route = owned(actor, routeId);
        if (!route.editable()) throw ApiException.conflict("ROUTE_NOT_SUBMITTABLE", "Only draft or rejected routes can be submitted");
        if (!profiles.existsById(route.getOperatorId()))
            throw ApiException.conflict("OPERATOR_PROFILE_REQUIRED", "Set the operator display name before submitting");
        route.setStatus(RouteStatus.PENDING_APPROVAL);
        route.setRejectionReason(null);
        route.setUpdatedAt(Instant.now(clock));
        return view(route);
    }

    @Transactional
    public RouteView approve(UUID routeId) {
        Route route = pending(routeId);
        route.setStatus(RouteStatus.APPROVED);
        route.setUpdatedAt(Instant.now(clock));
        return view(route);
    }

    @Transactional
    public RouteView reject(UUID routeId, String reason) {
        String text = Text.required(reason, "reason", 1000);
        Route route = pending(routeId);
        route.setStatus(RouteStatus.REJECTED);
        route.setRejectionReason(text);
        route.setUpdatedAt(Instant.now(clock));
        return view(route);
    }

    @Transactional(readOnly = true)
    public List<RouteView> mine(Actor actor) {
        return routes.findByOperatorIdOrderByCreatedAtDesc(actor.id()).stream().map(RouteService::view).toList();
    }

    @Transactional(readOnly = true)
    public RouteView preview(Actor actor, UUID routeId) {
        Route route = routes.findById(routeId).orElseThrow(ApiException::notFound);
        actor.requireOwnerOrAdmin(route.getOperatorId());
        return view(route);
    }

    @Transactional(readOnly = true)
    public PageResponse<RouteView> pendingApproval(int page, int size) {
        var result = routes.findByStatusOrderByUpdatedAtAsc(RouteStatus.PENDING_APPROVAL, PageRequest.of(page, size));
        return new PageResponse<>(result.map(RouteService::view).getContent(), page, size, result.getTotalElements());
    }

    private Route owned(Actor actor, UUID routeId) {
        Route route = routes.findForUpdate(routeId).orElseThrow(ApiException::notFound);
        actor.requireOwnerOrAdmin(route.getOperatorId());
        return route;
    }

    private Route pending(UUID routeId) {
        Route route = routes.findForUpdate(routeId).orElseThrow(ApiException::notFound);
        if (route.getStatus() != RouteStatus.PENDING_APPROVAL)
            throw ApiException.conflict("ROUTE_NOT_PENDING", "Only routes pending approval can be reviewed");
        return route;
    }

    private void apply(Route route, RouteRequest request) {
        if (request == null || request.originCityId() == null) throw ApiException.invalid("originCityId", "originCityId is required");
        if (request.destinationCityId() == null) throw ApiException.invalid("destinationCityId", "destinationCityId is required");
        if (request.originCityId().equals(request.destinationCityId()))
            throw ApiException.invalid("destinationCityId", "Origin and destination must differ");
        var origin = cities.find(request.originCityId()).orElseThrow(() -> ApiException.invalid("originCityId", "Unknown city"));
        var destination = cities.find(request.destinationCityId()).orElseThrow(() -> ApiException.invalid("destinationCityId", "Unknown city"));
        route.setOriginCityId(origin.id());
        route.setOriginCityName(origin.name());
        route.setDestinationCityId(destination.id());
        route.setDestinationCityName(destination.name());
        route.setDescription(Text.optional(request.description(), "description", 2000));
        route.setUpdatedAt(Instant.now(clock));
    }

    static RouteView view(Route r) {
        return new RouteView(r.getId(), r.getOperatorId(), r.getOriginCityId(), r.getOriginCityName(), r.getDestinationCityId(),
                r.getDestinationCityName(), r.getDescription(), r.getStatus(), r.getRejectionReason(), r.isActive(),
                r.getCreatedAt(), r.getUpdatedAt());
    }

    private static ProfileView view(OperatorProfile p) {
        return new ProfileView(p.getOperatorId(), p.getDisplayName(), p.getHotline());
    }
}
