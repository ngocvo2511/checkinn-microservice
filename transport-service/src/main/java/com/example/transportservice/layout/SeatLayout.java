package com.example.transportservice.layout;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public record SeatLayout(String code, String name, int decks, int rows, int columns, List<Seat> seats) {

    public record Seat(String code, int deck, int row, int column) {}

    public SeatLayout {
        if (code == null || !code.matches("^[A-Z0-9_]{1,40}$")) throw new IllegalStateException("Invalid layout code");
        if (seats == null || seats.isEmpty()) throw new IllegalStateException("Layout " + code + " has no seats");
        Set<String> codes = new LinkedHashSet<>();
        for (Seat seat : seats) {
            if (seat.code() == null || !seat.code().matches("^[A-Z0-9]{1,6}$") || !codes.add(seat.code()))
                throw new IllegalStateException("Layout " + code + " has an invalid or duplicate seat code");
        }
        seats = List.copyOf(seats);
    }

    public int capacity() {
        return seats.size();
    }

    public boolean hasSeat(String seatCode) {
        return seats.stream().anyMatch(seat -> seat.code().equals(seatCode));
    }
}
