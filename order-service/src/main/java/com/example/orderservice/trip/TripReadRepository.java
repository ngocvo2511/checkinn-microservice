package com.example.orderservice.trip;

import com.example.orderservice.domain.OrderLeg;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Read-only projections that trip views need from tables owned by other aggregates. */
public interface TripReadRepository extends Repository<OrderLeg, UUID> {

    interface ItemOrder {
        UUID getTripItemId();

        UUID getOrderId();
    }

    interface ItemCounts {
        UUID getTripId();

        long getItemCount();

        long getSellableCount();
    }

    @Query("""
            select l.tripItemId as tripItemId, o.id as orderId from OrderLeg l, TravelOrder o
            where o.id = l.orderId and l.tripItemId in :itemIds and o.state not in :finalStates
              and l.state not in (com.example.orderservice.domain.LegState.DROPPED,
                                  com.example.orderservice.domain.LegState.CANCELLED,
                                  com.example.orderservice.domain.LegState.CONFIRM_FAILED)
            order by o.createdAt desc
            """)
    List<ItemOrder> findActiveOrders(@Param("itemIds") Collection<UUID> itemIds,
                                     @Param("finalStates") Collection<com.example.orderservice.domain.OrderState> finalStates);

    @Query("""
            select i.tripId as tripId, count(i) as itemCount,
                   coalesce(sum(case when i.required is not null then 1 else 0 end), 0) as sellableCount
            from TripItem i where i.tripId in :tripIds group by i.tripId
            """)
    List<ItemCounts> countItems(@Param("tripIds") Collection<UUID> tripIds);
}
