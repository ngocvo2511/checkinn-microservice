package com.example.orderservice.trip;

import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.trip.dto.PageView;
import com.example.orderservice.trip.dto.TripDtos.ReorderRequest;
import com.example.orderservice.trip.dto.TripDtos.TripDayView;
import com.example.orderservice.trip.dto.TripDtos.TripDetail;
import com.example.orderservice.trip.dto.TripDtos.TripFromItinerary;
import com.example.orderservice.trip.dto.TripDtos.TripItemInput;
import com.example.orderservice.trip.dto.TripDtos.TripItemUpdate;
import com.example.orderservice.trip.dto.TripDtos.TripItemView;
import com.example.orderservice.trip.dto.TripDtos.TripRequest;
import com.example.orderservice.trip.dto.TripDtos.TripSummary;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/trips")
public class TripController {

    private final TripService trips;
    private final TripItemService tripItems;
    private final TripFromItineraryService fromItinerary;

    public TripController(TripService trips, TripItemService tripItems, TripFromItineraryService fromItinerary) {
        this.trips = trips;
        this.tripItems = tripItems;
        this.fromItinerary = fromItinerary;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public TripDetail create(@RequestBody TripRequest request) {
        return trips.create(CurrentUser.require(), request);
    }

    @PostMapping("/from-itinerary")
    public ResponseEntity<TripDetail> createFromItinerary(@RequestBody TripFromItinerary request) {
        TripFromItineraryService.Saved saved = fromItinerary.save(CurrentUser.require(), request);
        return ResponseEntity.status(saved.created() ? HttpStatus.CREATED : HttpStatus.OK).body(saved.trip());
    }

    @GetMapping
    public PageView<TripSummary> list(@RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return trips.list(CurrentUser.require(), page, size);
    }

    @GetMapping("/{tripId}")
    public TripDetail get(@PathVariable UUID tripId) {
        return trips.get(CurrentUser.require(), tripId);
    }

    @PutMapping("/{tripId}")
    public TripDetail update(@PathVariable UUID tripId, @RequestBody TripRequest request) {
        return trips.update(CurrentUser.require(), tripId, request);
    }

    @DeleteMapping("/{tripId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID tripId) {
        trips.delete(CurrentUser.require(), tripId);
    }

    @PostMapping("/{tripId}/days/{dayId}/items")
    @ResponseStatus(HttpStatus.CREATED)
    public TripItemView addItem(@PathVariable UUID tripId, @PathVariable UUID dayId, @RequestBody TripItemInput input) {
        return tripItems.add(CurrentUser.require(), tripId, dayId, input);
    }

    @PutMapping("/{tripId}/items/{itemId}")
    public TripItemView updateItem(@PathVariable UUID tripId, @PathVariable UUID itemId, @RequestBody TripItemUpdate update) {
        return tripItems.update(CurrentUser.require(), tripId, itemId, update);
    }

    @DeleteMapping("/{tripId}/items/{itemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteItem(@PathVariable UUID tripId, @PathVariable UUID itemId) {
        tripItems.delete(CurrentUser.require(), tripId, itemId);
    }

    @PutMapping("/{tripId}/days/{dayId}/items/order")
    public TripDayView reorder(@PathVariable UUID tripId, @PathVariable UUID dayId, @RequestBody ReorderRequest request) {
        return tripItems.reorder(CurrentUser.require(), tripId, dayId, request);
    }
}
