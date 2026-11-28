package com.example.transportservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "operator_profiles")
@Getter
@Setter
@NoArgsConstructor
public class OperatorProfile {
    @Id
    @Column(name = "operator_id")
    private UUID operatorId;
    @Column(name = "display_name", nullable = false)
    private String displayName;
    private String hotline;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
