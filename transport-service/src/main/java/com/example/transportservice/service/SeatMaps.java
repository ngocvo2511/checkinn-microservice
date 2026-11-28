package com.example.transportservice.service;

import com.example.transportservice.domain.Departure;
import com.example.transportservice.layout.SeatLayout;
import com.example.transportservice.repository.SeatQueries.SeatState;
import com.example.transportservice.web.dto.TransportDtos.LayoutView;
import com.example.transportservice.web.dto.TransportDtos.SeatMapView;
import com.example.transportservice.web.dto.TransportDtos.SeatView;

import java.util.Map;

final class SeatMaps {
    private SeatMaps() {}

    /** The public map collapses HELD and SOLD to UNAVAILABLE so it never reveals who holds or bought a seat. */
    static SeatMapView of(Departure departure, SeatLayout layout, Map<String, SeatState> active, boolean publicView) {
        var seats = layout.seats().stream().map(seat -> {
            SeatState state = active.get(seat.code());
            String status = state == null ? "AVAILABLE" : publicView ? "UNAVAILABLE" : state.name();
            return new SeatView(seat.code(), seat.deck(), seat.row(), seat.column(), status);
        }).toList();
        return new SeatMapView(departure.getId(), layout.code(), layout.name(), layout.decks(), layout.rows(), layout.columns(), seats);
    }

    static LayoutView layout(SeatLayout layout) {
        var seats = layout.seats().stream()
                .map(seat -> new SeatView(seat.code(), seat.deck(), seat.row(), seat.column(), "AVAILABLE")).toList();
        return new LayoutView(layout.code(), layout.name(), layout.capacity(), layout.decks(), layout.rows(), layout.columns(), seats);
    }
}
