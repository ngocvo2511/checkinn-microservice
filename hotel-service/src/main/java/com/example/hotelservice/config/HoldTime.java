package com.example.hotelservice.config;

/** How long a new room hold lasts. A hold keeps the deadline it was created with. */
@FunctionalInterface
public interface HoldTime {
    int minutes();
}
