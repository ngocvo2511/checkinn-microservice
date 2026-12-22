package com.example.placeservice.dto.response;

import com.example.placeservice.entity.PlacePhoto;
import lombok.Builder;

import java.io.Serializable;
import java.util.UUID;

@Builder
public record PlacePhotoDto(
        UUID id,
        String photoUrl,
        Integer displayOrder,
        String author,
        String license,
        String licenseUrl,
        String sourceUrl
) implements Serializable {

    public static PlacePhotoDto from(PlacePhoto photo) {
        return new PlacePhotoDto(photo.getId(), photo.getPhotoUrl(), photo.getDisplayOrder(),
                photo.getAuthor(), photo.getLicense(), photo.getLicenseUrl(), photo.getSourceUrl());
    }
}
