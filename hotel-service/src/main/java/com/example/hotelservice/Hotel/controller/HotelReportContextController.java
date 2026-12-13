package com.example.hotelservice.Hotel.controller;

import com.example.hotelservice.Hotel.service.HotelService;
import com.example.hotelservice.Room.service.RoomTypeService;
import com.example.hotelservice.City.repository.CityRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.UUID;

/** Service-only reporting context; never returns contact, documents, media or coordinates. */
@RestController
@RequestMapping("/internal/reports")
@RequiredArgsConstructor
public class HotelReportContextController {
    private final HotelService hotels;
    private final RoomTypeService rooms;
    private final CityRepository cities;
    public record ReportRoom(UUID id, Integer totalRooms) {}
    public record ReportHotel(UUID id, UUID ownerId, String name, String city, List<ReportRoom> roomTypes) {}
    public record OwnerHotel(UUID id, String name, String city) {}
    @GetMapping("/owners/{ownerId}/hotels")
    public org.springframework.http.ResponseEntity<List<OwnerHotel>> ownerHotels(@PathVariable UUID ownerId) {
        var owned = hotels.getByOwner(ownerId);
        var cityIds = owned.stream().map(com.example.hotelservice.Hotel.entity.Hotel::getCityId).filter(java.util.Objects::nonNull).distinct().toList();
        var cityNames = new java.util.HashMap<UUID, String>();
        cities.findAllById(cityIds).forEach(city -> cityNames.put(city.getId(), city.getName()));
        var result = owned.stream().map(hotel -> new OwnerHotel(hotel.getId(), hotel.getName(), cityNames.get(hotel.getCityId()))).toList();
        return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(result);
    }
    @GetMapping("/hotels/{id}")
    public org.springframework.http.ResponseEntity<ReportHotel> hotel(@PathVariable UUID id) {
        var hotel = hotels.getById(id);
        String city = cities.findById(hotel.getCityId()).map(com.example.hotelservice.City.entity.City::getName).orElse(null);
        var result = new ReportHotel(id, hotel.getOwnerId(), hotel.getName(), city,
                rooms.getByHotel(id).stream().map(room -> new ReportRoom(room.getId(), room.getTotalRooms())).toList());
        return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(result);
    }
    @GetMapping("/rooms/{id}")
    public org.springframework.http.ResponseEntity<ReportRoom> room(@PathVariable UUID id) {
        var room = rooms.getById(id);
        return org.springframework.http.ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(new ReportRoom(room.getId(), room.getTotalRooms()));
    }
}
