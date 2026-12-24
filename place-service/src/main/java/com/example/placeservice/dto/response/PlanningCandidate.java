package com.example.placeservice.dto.response;

import com.example.placeservice.enums.PlaceCategory;
import com.example.placeservice.enums.PlaceTheme;
import com.example.placeservice.service.OpeningHours.Window;

import java.util.List;
import java.util.UUID;

/** {@code hours} has seven entries, Monday first; an empty entry is a closed day. */
public record PlanningCandidate(
        UUID id,
        String name,
        PlaceCategory category,
        PlaceTheme theme,
        Double latitude,
        Double longitude,
        int priority,
        int visitMinutes,
        HoursSource hoursSource,
        String coverImageUrl,
        String descriptionUrl,
        List<List<Window>> hours
) {
    public enum HoursSource { RECORDED, ASSUMED }
}
