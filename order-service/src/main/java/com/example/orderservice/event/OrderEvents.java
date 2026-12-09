package com.example.orderservice.event;

import com.example.orderservice.domain.Allocation;
import com.example.orderservice.domain.EventOutboxStatus;
import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderEventOutboxEntry;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.Refund;
import com.example.orderservice.repository.OrderEventOutboxRepository;
import com.example.orderservice.saga.CommandIds;
import com.example.orderservice.saga.LockedOrder;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import java.util.UUID;

/** Writes order.events notifications (api-contract section 7) in the transaction of the state change. */
@Component
@RequiredArgsConstructor
public class OrderEvents {

    public static final String ORDER_CONFIRMED = "order.confirmed";
    public static final String ORDER_REFUND_COMPLETED = "order.refund.completed";
    public static final String ORDER_LEG_CANCELLED_BY_PROVIDER = "order.leg.cancelled_by_provider";
    public static final String ORDER_LEG_REMINDER = "order.leg.reminder";
    private static final DateTimeFormatter DAY_MONTH = DateTimeFormatter.ofPattern("dd/MM");

    private final OrderEventOutboxRepository outbox;
    private final Clock clock;

    /** Once per order: the event id is derived from the order, so a second call is a no-op. */
    public void orderConfirmed(LockedOrder locked) {
        Order order = locked.order();
        UUID eventId = CommandIds.event(order.getId(), ORDER_CONFIRMED);
        if (outbox.existsById(eventId)) return;
        Instant now = clock.instant();
        ObjectNode payload = common(eventId, "OrderConfirmed", now, order);
        payload.put("orderState", order.getState().name());
        payload.put("title", order.getTitle());
        payload.put("currency", order.getCurrency());
        payload.put("grossAmount", order.getGrossAmount());
        payload.put("discountAmount", order.getDiscountAmount());
        payload.put("netAmount", order.getNetAmount());
        payload.put("pointsUsed", order.getPointsUsed());
        long refundAmount = 0;
        ArrayNode legs = payload.putArray("legs");
        for (OrderLeg leg : locked.currentLegs()) {
            long net = locked.allocationOf(leg).map(Allocation::getNetAmount).orElse(0L);
            if (leg.getState() == LegState.CONFIRM_FAILED) refundAmount += net;
            legs.add(legLine(leg, net));
        }
        payload.put("refundAmount", refundAmount);
        payload.put("paidAt", order.getPaidAt() == null ? null : order.getPaidAt().toString());
        save(eventId, order, ORDER_CONFIRMED, payload, now);
    }

    /** Once per refund: the event id is derived from the refund. */
    public void refundCompleted(LockedOrder locked, Refund refund) {
        Order order = locked.order();
        UUID eventId = CommandIds.event(refund.getId(), ORDER_REFUND_COMPLETED);
        if (outbox.existsById(eventId)) return;
        Instant now = clock.instant();
        ObjectNode payload = common(eventId, "OrderRefundCompleted", now, order);
        payload.put("orderTitle", order.getTitle());
        payload.put("refundId", refund.getId().toString());
        Optional<Allocation> allocation = refund.getAllocationId() == null ? Optional.empty()
                : locked.allocations().stream().filter(a -> a.getId().equals(refund.getAllocationId())).findFirst();
        Optional<OrderLeg> leg = allocation.flatMap(a -> locked.findLeg(a.getLegId()));
        if (leg.isPresent()) {
            payload.set("leg", legLine(leg.get(), allocation.get().getNetAmount()));
        } else {
            payload.putNull("leg");
        }
        payload.put("reason", refund.getReason().name());
        payload.put("currency", order.getCurrency());
        payload.put("amount", refund.getAmount());
        payload.put("pointsReturned", refund.getPointsReturned());
        payload.put("externalRef", refund.getExternalRef());
        payload.put("completedAt", (refund.getCompletedAt() == null ? now : refund.getCompletedAt()).toString());
        save(eventId, order, ORDER_REFUND_COMPLETED, payload, now);
    }

    /** Once per leg: a leg is cancelled by its provider at most once. {@code refund} is null when nothing was left to refund. */
    public void legCancelledByProvider(LockedOrder locked, OrderLeg leg, String reasonCode, Refund refund) {
        Order order = locked.order();
        UUID eventId = CommandIds.event(leg.getId(), ORDER_LEG_CANCELLED_BY_PROVIDER);
        if (outbox.existsById(eventId)) return;
        Instant now = clock.instant();
        ObjectNode payload = common(eventId, "OrderLegCancelledByProvider", now, order);
        payload.put("orderTitle", order.getTitle());
        payload.set("leg", legLine(leg, locked.allocationOf(leg).map(Allocation::getNetAmount).orElse(0L)));
        payload.put("reasonCode", reasonCode);
        payload.put("currency", order.getCurrency());
        payload.put("refundAmount", refund == null ? 0 : refund.getAmount());
        payload.put("pointsReturned", refund == null ? 0 : refund.getPointsReturned());
        save(eventId, order, ORDER_LEG_CANCELLED_BY_PROVIDER, payload, now);
    }

    /**
     * Once per leg. Returns false when the entry already exists, which happens when an earlier run wrote it but did
     * not get to mark the leg.
     */
    public boolean legReminder(Order order, OrderLeg leg) {
        UUID eventId = CommandIds.event(leg.getId(), ORDER_LEG_REMINDER);
        if (outbox.existsById(eventId)) return false;
        Instant now = clock.instant();
        ObjectNode payload = common(eventId, "OrderLegReminder", now, order);
        payload.put("orderTitle", order.getTitle());
        payload.put("orderUrlPath", "/orders/" + order.getId());
        ObjectNode line = legLine(leg, 0);
        line.remove("netAmount");
        payload.set("leg", line);
        save(eventId, order, ORDER_LEG_REMINDER, payload, now);
        return true;
    }

    private void save(UUID eventId, Order order, String routingKey, ObjectNode payload, Instant now) {
        OrderEventOutboxEntry entry = new OrderEventOutboxEntry();
        entry.setId(eventId);
        entry.setOrderId(order.getId());
        entry.setRoutingKey(routingKey);
        entry.setPayload(payload);
        entry.setStatus(EventOutboxStatus.PENDING);
        entry.setNextAttemptAt(now);
        entry.setCreatedAt(now);
        outbox.save(entry);
    }

    private static ObjectNode common(UUID eventId, String type, Instant now, Order order) {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("eventId", eventId.toString());
        node.put("eventType", type);
        node.put("occurredAt", now.toString());
        node.put("orderId", order.getId().toString());
        node.put("userId", order.getOwnerUserId().toString());
        node.put("userEmail", order.getContactEmail());
        node.put("userName", order.getContactName());
        return node;
    }

    public static ObjectNode legLine(OrderLeg leg, long netAmount) {
        ObjectNode line = JsonNodeFactory.instance.objectNode();
        line.put("legId", leg.getId().toString());
        line.put("legType", leg.getLegType().name());
        line.put("state", leg.getState().name());
        line.put("required", leg.isRequired());
        line.put("title", title(leg));
        line.put("subtitle", subtitle(leg));
        line.put("startsAt", leg.getServiceStartsAt() == null ? null : leg.getServiceStartsAt().toString());
        line.put("endsAt", leg.getServiceEndsAt() == null ? null : leg.getServiceEndsAt().toString());
        line.put("netAmount", netAmount);
        return line;
    }

    private static String title(OrderLeg leg) {
        JsonNode d = leg.getDisplay();
        return switch (leg.getLegType()) {
            case HOTEL -> joined(text(d, "hotelName"), " – ", text(d, "roomTypeName"));
            case BUS -> joined(text(d, "originCityName"), " → ", text(d, "destinationCityName"));
            case TOUR -> text(d, "tourTitle");
        };
    }

    private static String subtitle(OrderLeg leg) {
        JsonNode s = leg.getProviderItem();
        return switch (leg.getLegType()) {
            case HOTEL -> dayMonth(text(s, "checkInDate")) + " → " + dayMonth(text(s, "checkOutDate"))
                    + " · " + s.path("quantity").asInt() + " phòng";
            case BUS -> s.path("seatCodes").size() + " ghế";
            case TOUR -> dayMonth(text(s, "startDate") != null ? text(s, "startDate") : text(leg.getDisplay(), "startDate"))
                    + " · " + s.path("slots").asInt() + " khách";
        };
    }

    private static String dayMonth(String date) {
        if (date == null) return "";
        try {
            return LocalDate.parse(date).format(DAY_MONTH);
        } catch (DateTimeParseException e) {
            return date;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static String joined(String a, String separator, String b) {
        if (a == null) return b == null ? "" : b;
        return b == null ? a : a + separator + b;
    }
}
