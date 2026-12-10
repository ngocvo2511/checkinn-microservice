package com.example.revenueservice.controller;

import com.example.revenueservice.dto.*;
import com.example.revenueservice.service.OperatorRevenueService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/reports")
@RequiredArgsConstructor
public class OperatorRevenueController {
    private final OperatorRevenueService service;

    @GetMapping("/operator/revenue")
    public OperatorRevenueResponse operatorRevenue(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String groupBy,
            @RequestParam(required = false) String operatorId,
            @AuthenticationPrincipal Jwt actor) {
        Vertical vertical = operatorVertical(actor, operatorId);
        return service.revenue(vertical, actor.getSubject(), from, to, GroupBy.fromString(groupBy));
    }

    @GetMapping("/operator/summary")
    public OperatorSummaryResponse operatorSummary(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String operatorId,
            @AuthenticationPrincipal Jwt actor) {
        Vertical vertical = operatorVertical(actor, operatorId);
        return service.summary(vertical, actor.getSubject(), from, to);
    }

    @GetMapping("/admin/operators/{operatorId}/revenue")
    public OperatorRevenueResponse adminOperatorRevenue(
            @PathVariable String operatorId,
            @RequestParam String vertical,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String groupBy,
            @AuthenticationPrincipal Jwt actor) {
        requireAdmin(actor);
        com.example.revenueservice.contract.UuidContract.required(operatorId);
        return service.revenue(Vertical.operatorVertical(vertical), operatorId, from, to, GroupBy.fromString(groupBy));
    }

    @GetMapping("/admin/verticals")
    public VerticalSummaryResponse adminVerticals(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @AuthenticationPrincipal Jwt actor) {
        requireAdmin(actor);
        return service.verticals(from, to);
    }

    private static Vertical operatorVertical(Jwt actor, String operatorId) {
        Vertical vertical = switch (String.valueOf(actor.getClaimAsString("role"))) {
            case "TRANSPORT_OPERATOR" -> Vertical.BUS;
            case "TOUR_OPERATOR" -> Vertical.TOUR;
            default -> throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Operator role required");
        };
        String subject = actor.getSubject();
        if (subject == null || subject.isBlank() || (operatorId != null && !operatorId.equals(subject))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Operator scope mismatch");
        }
        return vertical;
    }

    private static void requireAdmin(Jwt actor) {
        if (!"ADMIN".equals(actor.getClaimAsString("role"))) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Admin required");
    }
}
