package com.example.hotelservice.Hotel.controller;

import com.example.hotelservice.Hotel.service.HotelLegalChangeService;
import com.example.hotelservice.Hotel.service.HotelLegalChangeService.View;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

@RestController @RequestMapping("/hotels") @RequiredArgsConstructor
public class HotelLegalChangeController {
    private final HotelLegalChangeService legalChanges;
    public record Decision(String reason) {}
    private UUID actor(Jwt jwt) { if (jwt == null) throw new AccessDeniedException("Authentication required"); return UUID.fromString(jwt.getSubject()); }
    private boolean admin(Jwt jwt) { return jwt != null && "ADMIN".equals(jwt.getClaimAsString("role")); }
    private static <T> ResponseEntity<T> noStore(T body) { return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body); }

    @GetMapping("/{hotelId}/legal-changes")
    public ResponseEntity<List<View>> history(@PathVariable UUID hotelId, @AuthenticationPrincipal Jwt jwt) {
        return noStore(legalChanges.history(hotelId, actor(jwt), admin(jwt)));
    }

    @PostMapping(value = "/{hotelId}/legal-changes", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<View> propose(
            @PathVariable UUID hotelId,
            @RequestParam(required = false) String businessLicenseNumber,
            @RequestParam(required = false) String taxId,
            @RequestParam(required = false) String operationLicenseNumber,
            @RequestParam(required = false) String ownerIdentityNumber,
            @RequestParam(required = false) MultipartFile businessLicense,
            @RequestParam(required = false) MultipartFile operationLicense,
            @RequestParam(required = false) MultipartFile ownerIdentityFront,
            @RequestParam(required = false) MultipartFile ownerIdentityBack,
            @AuthenticationPrincipal Jwt jwt) {
        return noStore(legalChanges.propose(hotelId, actor(jwt),
                new HotelLegalChangeService.Fields(businessLicenseNumber, taxId, operationLicenseNumber, ownerIdentityNumber),
                new HotelLegalChangeService.Documents(businessLicense, operationLicense, ownerIdentityFront, ownerIdentityBack)));
    }

    @GetMapping("/legal-changes/pending")
    public ResponseEntity<List<View>> pending(@AuthenticationPrincipal Jwt jwt) {
        actor(jwt);
        return noStore(legalChanges.pending(admin(jwt)));
    }

    @PostMapping("/legal-changes/{id}/approve")
    public ResponseEntity<View> approve(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        return noStore(legalChanges.approve(id, actor(jwt), admin(jwt)));
    }

    @PostMapping("/legal-changes/{id}/reject")
    public ResponseEntity<View> reject(@PathVariable UUID id, @RequestBody Decision decision, @AuthenticationPrincipal Jwt jwt) {
        return noStore(legalChanges.reject(id, decision == null ? null : decision.reason(), actor(jwt), admin(jwt)));
    }
}
