package com.example.tourservice.web;

import com.example.tourservice.security.Actor;
import com.example.tourservice.service.TourCatalogService;
import com.example.tourservice.web.dto.PageResponse;
import com.example.tourservice.web.dto.TourDtos.ReasonRequest;
import com.example.tourservice.web.dto.TourDtos.TourView;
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
@RequestMapping("/api/tours/admin")
@RequiredArgsConstructor
public class AdminTourController {

    private final TourCatalogService catalog;

    @GetMapping("/tours/pending")
    public PageResponse<TourView> pending(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int size) {
        requireAdmin(jwt);
        if (page < 0 || size < 1 || size > 100) throw ApiException.badRequest("page or size is out of range");
        return catalog.pendingApproval(page, size);
    }

    @PostMapping("/tours/{tourId}/approve")
    public TourView approve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tourId) {
        requireAdmin(jwt);
        return catalog.approve(tourId);
    }

    @PostMapping("/tours/{tourId}/reject")
    public TourView reject(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tourId, @RequestBody ReasonRequest request) {
        requireAdmin(jwt);
        return catalog.reject(tourId, request == null ? null : request.reason());
    }

    private static void requireAdmin(Jwt jwt) {
        if (!Actor.require(jwt).admin()) throw ApiException.forbidden();
    }
}
