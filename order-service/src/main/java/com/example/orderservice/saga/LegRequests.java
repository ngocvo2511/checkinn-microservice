package com.example.orderservice.saga;

import com.checkinn.leg.v1.BusSeats;
import com.checkinn.leg.v1.CancelInitiator;
import com.checkinn.leg.v1.CancelRequest;
import com.checkinn.leg.v1.ConfirmRequest;
import com.checkinn.leg.v1.GuestContact;
import com.checkinn.leg.v1.HoldRequest;
import com.checkinn.leg.v1.HotelRooms;
import com.checkinn.leg.v1.LegItem;
import com.checkinn.leg.v1.LegQuote;
import com.checkinn.leg.v1.QuoteRequest;
import com.checkinn.leg.v1.ReleaseRequest;
import com.checkinn.leg.v1.TourSlots;
import com.example.orderservice.domain.LegType;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Builds leg provider requests from a leg's selection (api-contract 2.1, mapped 1:1 onto leg_provider.proto). */
public final class LegRequests {

    private static final Pattern SEAT_CODE = Pattern.compile("^[A-Z0-9]{1,8}$");

    private LegRequests() {
    }

    /** @throws IllegalArgumentException when the selection does not satisfy the contract's validation rules */
    public static LegItem item(LegType type, JsonNode selection) {
        if (selection == null || !selection.isObject()) throw new IllegalArgumentException("selection must be an object");
        return switch (type) {
            case HOTEL -> LegItem.newBuilder().setHotel(hotel(selection)).build();
            case BUS -> LegItem.newBuilder().setBus(bus(selection)).build();
            case TOUR -> LegItem.newBuilder().setTour(TourSlots.newBuilder()
                    .setDepartureId(uuid(selection, "departureId"))
                    .setSlots(range(selection, "slots", 1, 20))).build();
        };
    }

    private static HotelRooms hotel(JsonNode selection) {
        LocalDate checkIn = date(selection, "checkInDate");
        LocalDate checkOut = date(selection, "checkOutDate");
        long nights = ChronoUnit.DAYS.between(checkIn, checkOut);
        if (nights < 1 || nights > 30) throw new IllegalArgumentException("checkOutDate must be 1..30 nights after checkInDate");
        return HotelRooms.newBuilder()
                .setHotelId(uuid(selection, "hotelId"))
                .setRoomTypeId(uuid(selection, "roomTypeId"))
                .setCheckInDate(checkIn.toString())
                .setCheckOutDate(checkOut.toString())
                .setQuantity(range(selection, "quantity", 1, 10))
                .setAdults(range(selection, "adults", 1, Integer.MAX_VALUE))
                .setChildren(range(selection, "children", 0, Integer.MAX_VALUE))
                .build();
    }

    private static BusSeats bus(JsonNode selection) {
        JsonNode seats = selection.get("seatCodes");
        if (seats == null || !seats.isArray() || seats.isEmpty() || seats.size() > 10) {
            throw new IllegalArgumentException("seatCodes must hold 1..10 codes");
        }
        BusSeats.Builder builder = BusSeats.newBuilder().setDepartureId(uuid(selection, "departureId"));
        Set<String> seen = new HashSet<>();
        for (JsonNode seat : seats) {
            if (!seat.isTextual() || !SEAT_CODE.matcher(seat.asText()).matches() || !seen.add(seat.asText())) {
                throw new IllegalArgumentException("seatCodes must be distinct codes matching " + SEAT_CODE.pattern());
            }
            builder.addSeatCodes(seat.asText());
        }
        return builder.build();
    }

    private static String uuid(JsonNode selection, String field) {
        JsonNode value = selection.get(field);
        if (value == null || !value.isTextual()) throw new IllegalArgumentException(field + " is required");
        try {
            return UUID.fromString(value.asText()).toString();
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(field + " must be a UUID");
        }
    }

    private static LocalDate date(JsonNode selection, String field) {
        JsonNode value = selection.get(field);
        if (value == null || !value.isTextual()) throw new IllegalArgumentException(field + " is required");
        try {
            return LocalDate.parse(value.asText());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(field + " must be YYYY-MM-DD");
        }
    }

    private static int range(JsonNode selection, String field, int min, int max) {
        JsonNode value = selection.get(field);
        if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()) throw new IllegalArgumentException(field + " is required");
        int number = value.asInt();
        if (number < min || number > max) throw new IllegalArgumentException(field + " is out of range");
        return number;
    }

    public static QuoteRequest quote(OrderLeg leg) {
        return QuoteRequest.newBuilder().setItem(item(leg.getLegType(), leg.getProviderItem())).build();
    }

    public static HoldRequest hold(UUID commandId, Order order, OrderLeg leg, LegQuote quote) {
        return HoldRequest.newBuilder()
                .setCommandId(commandId.toString())
                .setOrderLegId(leg.getId().toString())
                .setOwnerUserId(order.getOwnerUserId().toString())
                .setItem(item(leg.getLegType(), leg.getProviderItem()))
                .setQuote(quote)
                .setOrderId(order.getId().toString())
                .setContact(GuestContact.newBuilder()
                        .setFullName(order.getContactName())
                        .setEmail(order.getContactEmail())
                        .setPhone(order.getContactPhone()))
                .build();
    }

    public static ConfirmRequest confirm(UUID commandId, OrderLeg leg, long paidAmount) {
        return ConfirmRequest.newBuilder().setCommandId(commandId.toString()).setHoldRef(leg.getHoldRef())
                .setPaidAmount(paidAmount).build();
    }

    public static ReleaseRequest release(UUID commandId, OrderLeg leg) {
        return ReleaseRequest.newBuilder().setCommandId(commandId.toString()).setHoldRef(leg.getHoldRef()).build();
    }

    public static CancelRequest cancel(UUID commandId, OrderLeg leg, com.example.orderservice.domain.CancelInitiator initiator) {
        CancelInitiator wire = switch (initiator) {
            case GUEST -> CancelInitiator.CANCEL_INITIATOR_GUEST;
            case COMPENSATION -> CancelInitiator.CANCEL_INITIATOR_COMPENSATION;
            case PROVIDER -> throw new IllegalArgumentException("Providers cancel on their own; order-service never sends PROVIDER");
        };
        return CancelRequest.newBuilder().setCommandId(commandId.toString()).setLegRef(leg.getLegRef()).setInitiator(wire).build();
    }
}
