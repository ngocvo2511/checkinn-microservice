package com.example.orderservice.order;

import com.example.orderservice.config.OrderSagaProperties;
import com.example.orderservice.domain.LegState;
import com.example.orderservice.domain.LegType;
import com.example.orderservice.domain.Order;
import com.example.orderservice.domain.OrderLeg;
import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.Trip;
import com.example.orderservice.domain.TripDay;
import com.example.orderservice.domain.TripItem;
import com.example.orderservice.repository.OrderLegRepository;
import com.example.orderservice.repository.OrderRepository;
import com.example.orderservice.repository.TripDayRepository;
import com.example.orderservice.repository.TripRepository;
import com.example.orderservice.repository.TripItemRepository;
import com.example.orderservice.saga.LegRequests;
import com.example.orderservice.saga.LegSchedule;
import com.example.orderservice.saga.SagaEngine;
import com.example.orderservice.saga.SagaTransitions;
import com.example.orderservice.security.CurrentUser;
import com.example.orderservice.security.OwnerAccess;
import com.example.orderservice.web.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** O1: snapshots the selected sellable trip items into a new order and starts the saga. */
@Service
@RequiredArgsConstructor
public class OrderCheckoutService {

    public record ContactInput(String fullName, String email, String phone) {}

    public record CheckoutRequest(UUID tripId, List<UUID> itemIds, ContactInput contact) {}

    public record CheckoutResult(OrderViews.OrderDetail order, boolean created) {}

    private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9_-]{8,100}$");
    private static final Pattern PHONE = Pattern.compile("^\\+?[0-9]{7,15}$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final OrderRepository orders;
    private final OrderLegRepository legs;
    private final TripRepository trips;
    private final TripDayRepository days;
    private final TripItemRepository items;
    private final SagaTransitions transitions;
    private final SagaEngine engine;
    private final OrderQueryService queries;
    private final OrderSagaProperties properties;
    private final Clock clock;

    public static void validateKey(String key) {
        if (key == null || key.isBlank()) throw ApiException.badRequest("IDEMPOTENCY_KEY_REQUIRED", "Idempotency-Key header is required");
        if (!IDEMPOTENCY_KEY.matcher(key).matches()) throw ApiException.invalid("Idempotency-Key", "must match " + IDEMPOTENCY_KEY.pattern());
    }

    /** Replay of an earlier checkout with this key: same input returns it, any other input is a conflict. */
    @Transactional(readOnly = true)
    public Optional<CheckoutResult> replay(CurrentUser user, String key, CheckoutRequest request) {
        return orders.findByOwnerUserIdAndIdempotencyKey(user.id(), key).map(existing -> {
            if (!existing.getRequestHash().equals(hash(request))) {
                throw ApiException.conflict("IDEMPOTENCY_CONFLICT", "This Idempotency-Key was used for a different checkout");
            }
            return new CheckoutResult(queries.detail(existing), false);
        });
    }

    @Transactional
    public CheckoutResult checkout(CurrentUser user, String key, CheckoutRequest request) {
        validateKey(key);
        validate(request);
        Optional<CheckoutResult> earlier = replay(user, key, request);
        if (earlier.isPresent()) return earlier.get();
        // The trip row is locked before the order exists (lock order trip -> order) so two checkouts of one trip
        // cannot both pass the active-order check.
        Trip trip = OwnerAccess.owned(trips.findByIdForUpdate(request.tripId()), Trip::getOwnerUserId, user);
        Optional<CheckoutResult> raced = replay(user, key, request);
        if (raced.isPresent()) return raced.get();

        Map<UUID, Integer> dayIndex = days.findByTripIdOrderByDayIndexAsc(trip.getId()).stream()
                .collect(Collectors.toMap(TripDay::getId, TripDay::getDayIndex));
        List<TripItem> selected = new ArrayList<>();
        for (UUID itemId : new TreeSet<>(request.itemIds())) {
            selected.add(items.findByIdAndTripId(itemId, trip.getId()).orElseThrow(ApiException::notFound));
        }
        List<TripItem> sellable = selected.stream().filter(item -> item.getItemType().sellable())
                .sorted(Comparator.comparing((TripItem item) -> dayIndex.getOrDefault(item.getTripDayId(), Integer.MAX_VALUE))
                        .thenComparingInt(TripItem::getSortOrder).thenComparing(item -> item.getId().toString()))
                .toList();
        if (sellable.isEmpty()) throw ApiException.badRequest("NO_SELLABLE_ITEMS", "Select at least one hotel, bus or tour item");

        List<UUID> busy = legs.findTripItemsInActiveOrders(sellable.stream().map(TripItem::getId).toList(), OrderState.FINAL);
        if (!busy.isEmpty()) {
            Map<String, String> fields = new LinkedHashMap<>();
            busy.stream().distinct().sorted(Comparator.comparing(UUID::toString)).forEach(id -> fields.put(id.toString(), "ITEM_IN_ACTIVE_ORDER"));
            throw new ApiException(HttpStatus.CONFLICT, "ITEM_IN_ACTIVE_ORDER", "Some items are already in an active order", fields);
        }

        Order order = new Order();
        order.setOwnerUserId(user.id());
        order.setTripId(trip.getId());
        order.setTitle(trip.getTitle());
        order.setState(OrderState.HOLDING);
        order.setIdempotencyKey(key);
        order.setRequestHash(hash(request));
        order.setContactName(request.contact().fullName().trim());
        order.setContactEmail(request.contact().email().trim());
        order.setContactPhone(request.contact().phone().trim());
        order.setHoldingDeadline(clock.instant().plus(properties.holdingDeadline()));
        orders.saveAndFlush(order);
        transitions.created(order, "CHECKOUT");

        for (TripItem item : sellable) {
            LegType type = item.getItemType().legType().orElseThrow();
            try {
                LegRequests.item(type, item.getSelection());
            } catch (IllegalArgumentException invalid) {
                throw ApiException.invalid(item.getId().toString(), invalid.getMessage());
            }
            OrderLeg leg = new OrderLeg();
            leg.setOrderId(order.getId());
            leg.setLegType(type);
            leg.setState(LegState.PENDING);
            leg.setRequired(Boolean.TRUE.equals(item.getRequired()));
            leg.setTripItemId(item.getId());
            leg.setProviderItem(item.getSelection().deepCopy());
            leg.setDisplay(item.getDisplay().deepCopy());
            LegSchedule.apply(leg);
            legs.save(leg);
            transitions.created(leg, "CHECKOUT");
            engine.begin(leg);
        }
        return new CheckoutResult(queries.detail(order), true);
    }

    private static void validate(CheckoutRequest request) {
        if (request == null || request.tripId() == null) throw ApiException.invalid("tripId", "is required");
        if (request.itemIds() == null || request.itemIds().isEmpty() || request.itemIds().size() > 20
                || request.itemIds().stream().anyMatch(java.util.Objects::isNull)) {
            throw ApiException.invalid("itemIds", "must hold 1..20 item ids");
        }
        ContactInput contact = request.contact();
        if (contact == null) throw ApiException.invalid("contact", "is required");
        if (contact.fullName() == null || contact.fullName().isBlank() || contact.fullName().trim().length() > 255) {
            throw ApiException.invalid("contact.fullName", "must be 1..255 characters");
        }
        if (contact.email() == null || contact.email().trim().length() > 255 || !EMAIL.matcher(contact.email().trim()).matches()) {
            throw ApiException.invalid("contact.email", "must be a valid email");
        }
        if (contact.phone() == null || !PHONE.matcher(contact.phone().trim()).matches()) {
            throw ApiException.invalid("contact.phone", "must match " + PHONE.pattern());
        }
    }

    static String hash(CheckoutRequest request) {
        Set<String> ids = request.itemIds().stream().map(UUID::toString).collect(Collectors.toCollection(TreeSet::new));
        ContactInput c = request.contact();
        String canonical = String.join("\n", request.tripId().toString(), String.join(",", ids),
                c.fullName().trim(), c.email().trim(), c.phone().trim());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }
}
