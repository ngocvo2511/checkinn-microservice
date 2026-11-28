package com.example.transportservice.web;

import com.example.transportservice.security.Actor;
import com.example.transportservice.service.RouteService;
import com.example.transportservice.web.dto.PageResponse;
import com.example.transportservice.web.dto.TransportDtos.ReasonRequest;
import com.example.transportservice.web.dto.TransportDtos.RouteView;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/transport/admin")
@RequiredArgsConstructor
public class AdminTransportController {

    private final RouteService routes;

    @GetMapping("/routes/pending")
    public PageResponse<RouteView> pending(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "20") int size) {
        requireAdmin(jwt);
        if (page < 0 || size < 1 || size > 100) throw ApiException.badRequest("page or size is out of range");
        return routes.pendingApproval(page, size);
    }

    @PostMapping("/routes/{routeId}/approve")
    public RouteView approve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID routeId) {
        requireAdmin(jwt);
        return routes.approve(routeId);
    }

    @PostMapping("/routes/{routeId}/reject")
    public RouteView reject(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID routeId, @RequestBody ReasonRequest request) {
        requireAdmin(jwt);
        return routes.reject(routeId, request == null ? null : request.reason());
    }

    private static void requireAdmin(Jwt jwt) {
        if (!Actor.require(jwt).admin()) throw ApiException.forbidden();
    }
}
