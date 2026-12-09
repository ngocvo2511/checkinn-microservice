package com.example.orderservice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Version;
import lombok.Getter;

import java.util.UUID;

/**
 * Ids are assigned on construction so command IDs and child rows can be derived before the first flush; a null
 * version is what tells Spring Data the row is new.
 */
@Getter
@MappedSuperclass
public abstract class VersionedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id = UUID.randomUUID();

    @Version
    @Column(name = "version", nullable = false)
    private Long version;
}
