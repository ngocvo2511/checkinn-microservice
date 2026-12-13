package com.example.hotelservice.Hotel.entity;

import com.example.hotelservice.Hotel.enums.LegalChangeStatus;
import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

/** Owner-proposed legal identity change of an APPROVED hotel; null proposed values mean "unchanged". */
@Entity @Table(name = "hotel_legal_change_requests")
@Getter @Setter @NoArgsConstructor
public class HotelLegalChangeRequest {
    @Id private UUID id;
    @Column(nullable = false) private UUID hotelId;
    @Column(nullable = false) private UUID ownerId;
    @Column(length = 50) private String businessLicenseNumber;
    @Column(length = 50) private String taxId;
    @Column(length = 50) private String operationLicenseNumber;
    @Column(length = 50) private String ownerIdentityNumber;
    @Column(length = 255) private String businessLicenseFilePath;
    @Column(length = 255) private String operationLicenseFilePath;
    @Column(length = 255) private String ownerIdentityFrontPath;
    @Column(length = 255) private String ownerIdentityBackPath;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private LegalChangeStatus status;
    @Column(length = 1000) private String reason;
    @Column(nullable = false) private long baseRevision;
    @Column(nullable = false) private Instant createdAt;
    private Instant decidedAt;
    private UUID decidedBy;
}
