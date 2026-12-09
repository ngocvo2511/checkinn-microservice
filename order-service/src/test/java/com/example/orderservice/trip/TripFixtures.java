package com.example.orderservice.trip;

import com.example.orderservice.domain.Trip;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.lang.reflect.Field;
import java.time.LocalDate;
import java.util.UUID;

final class TripFixtures {

    static final ObjectMapper MAPPER = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private TripFixtures() {
    }

    static Trip trip(UUID owner, String start, String end) {
        Trip trip = new Trip();
        trip.setOwnerUserId(owner);
        trip.setTitle("Da Nang");
        trip.setDestination("Da Nang");
        trip.setStartDate(LocalDate.parse(start));
        trip.setEndDate(LocalDate.parse(end));
        setVersion(trip, 3L);
        return trip;
    }

    static void setVersion(Object entity, Long version) {
        try {
            Class<?> type = entity.getClass();
            while (type != null) {
                try {
                    Field field = type.getDeclaredField("version");
                    field.setAccessible(true);
                    field.set(entity, version);
                    return;
                } catch (NoSuchFieldException next) {
                    type = type.getSuperclass();
                }
            }
        } catch (IllegalAccessException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
