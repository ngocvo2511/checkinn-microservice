package com.example.transportservice.web;

import com.example.transportservice.service.PublicCatalogService;
import com.example.transportservice.web.dto.PageResponse;
import com.example.transportservice.web.dto.TransportDtos.DepartureSummary;
import com.example.transportservice.web.dto.TransportDtos.LayoutView;
import com.example.transportservice.web.dto.TransportDtos.SeatMapView;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/transport")
@RequiredArgsConstructor
public class PublicTransportController {

    private final PublicCatalogService catalog;

    @GetMapping("/departures/search")
    public PageResponse<DepartureSummary> search(@RequestParam UUID originCityId, @RequestParam UUID destinationCityId,
                                                 @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                                                 @RequestParam(defaultValue = "0") int page,
                                                 @RequestParam(defaultValue = "20") int size) {
        return catalog.search(originCityId, destinationCityId, date, page, size);
    }

    @GetMapping("/departures/{departureId}")
    public DepartureSummary departure(@PathVariable UUID departureId) {
        return catalog.departure(departureId);
    }

    @GetMapping("/departures/{departureId}/seats")
    public SeatMapView seats(@PathVariable UUID departureId) {
        return catalog.seatMap(departureId);
    }

    @GetMapping("/layouts")
    public List<LayoutView> layouts() {
        return catalog.layouts();
    }
}
