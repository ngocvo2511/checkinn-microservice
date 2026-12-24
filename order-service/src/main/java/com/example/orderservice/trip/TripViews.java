package com.example.orderservice.trip;

import com.example.orderservice.domain.OrderState;
import com.example.orderservice.domain.Trip;
import com.example.orderservice.domain.TripDay;
import com.example.orderservice.domain.TripItem;
import com.example.orderservice.trip.dto.TripDtos.TripDayView;
import com.example.orderservice.trip.dto.TripDtos.TripDetail;
import com.example.orderservice.trip.dto.TripDtos.TripItemView;
import com.example.orderservice.trip.dto.TripDtos.TripSummary;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class TripViews {

    private final TripReadRepository reads;

    public TripViews(TripReadRepository reads) {
        this.reads = reads;
    }

    public TripSummary summary(Trip trip, long itemCount, long sellableCount) {
        return new TripSummary(trip.getId(), trip.getTitle(), trip.getDestination(), trip.getStartDate(), trip.getEndDate(),
                TripValidator.dayCount(trip.getStartDate(), trip.getEndDate()), (int) itemCount, (int) sellableCount,
                trip.getCreatedAt(), trip.getUpdatedAt());
    }

    public Map<UUID, long[]> counts(Collection<UUID> tripIds) {
        Map<UUID, long[]> result = new HashMap<>();
        if (tripIds.isEmpty()) return result;
        reads.countItems(tripIds).forEach(row -> result.put(row.getTripId(), new long[]{row.getItemCount(), row.getSellableCount()}));
        return result;
    }

    public TripDetail detail(Trip trip, List<TripDay> days, List<TripItem> items) {
        Map<UUID, UUID> activeOrders = activeOrders(items);
        long sellable = items.stream().filter(item -> item.getRequired() != null).count();
        List<TripDayView> dayViews = days.stream().sorted(Comparator.comparingInt(TripDay::getDayIndex))
                .map(day -> dayView(day, items.stream().filter(item -> item.getTripDayId().equals(day.getId())).toList(), activeOrders))
                .toList();
        TripSummary summary = summary(trip, items.size(), sellable);
        return new TripDetail(summary.id(), summary.title(), summary.destination(), summary.startDate(), summary.endDate(),
                summary.dayCount(), summary.itemCount(), summary.sellableItemCount(), summary.createdAt(), summary.updatedAt(),
                trip.getVersion(), dayViews);
    }

    public TripDayView day(TripDay day, List<TripItem> dayItems) {
        return dayView(day, dayItems, activeOrders(dayItems));
    }

    public TripItemView item(TripItem item) {
        return itemView(item, activeOrders(List.of(item)).get(item.getId()));
    }

    private TripDayView dayView(TripDay day, List<TripItem> dayItems, Map<UUID, UUID> activeOrders) {
        List<TripItemView> views = dayItems.stream().sorted(Comparator.comparingInt(TripItem::getSortOrder))
                .map(item -> itemView(item, activeOrders.get(item.getId()))).toList();
        return new TripDayView(day.getId(), day.getDayIndex(), day.getDayDate(), views);
    }

    private TripItemView itemView(TripItem item, UUID activeOrderId) {
        return new TripItemView(item.getId(), item.getTripDayId(), item.getItemType(), item.getSortOrder(), item.getTitle(),
                item.getNote(), item.getRequired(), item.getSelection(), item.getDisplay(), activeOrderId, item.getVersion(),
                item.getCreatedAt(), item.getUpdatedAt(), item.getPlannedStart(), item.getPlannedEnd());
    }

    private Map<UUID, UUID> activeOrders(Collection<TripItem> items) {
        List<UUID> sellableIds = items.stream().filter(item -> item.getRequired() != null).map(TripItem::getId).toList();
        Map<UUID, UUID> result = new HashMap<>();
        if (sellableIds.isEmpty()) return result;
        reads.findActiveOrders(sellableIds, OrderState.FINAL).forEach(row -> result.putIfAbsent(row.getTripItemId(), row.getOrderId()));
        return result;
    }
}
