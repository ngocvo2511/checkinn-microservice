package com.example.tourservice.web;

import com.example.tourservice.service.PublicTourService;
import com.example.tourservice.web.dto.PageResponse;
import com.example.tourservice.web.dto.TourDtos.PublicTour;
import com.example.tourservice.web.dto.TourDtos.TourDepartureListing;
import com.example.tourservice.web.dto.TourDtos.TourSummary;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/tours")
@RequiredArgsConstructor
public class PublicTourController {

    private final PublicTourService catalog;

    @GetMapping("/search")
    public PageResponse<TourSummary> search(@RequestParam UUID destinationCityId,
                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "20") int size) {
        return catalog.search(destinationCityId, from, to, page, size);
    }

    @GetMapping("/departures/{departureId}")
    public TourDepartureListing departure(@PathVariable UUID departureId) {
        return catalog.departure(departureId);
    }

    @GetMapping("/{tourId}")
    public PublicTour tour(@PathVariable UUID tourId) {
        return catalog.tour(tourId);
    }
}
