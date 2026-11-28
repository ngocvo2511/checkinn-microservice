package com.example.transportservice.repository;

import com.example.transportservice.domain.Departure;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DepartureRepository extends JpaRepository<Departure, UUID> {
    List<Departure> findByRouteIdOrderByDepartureAtAsc(UUID routeId);

    @Query("""
            select count(d) > 0 from Departure d
            where d.vehicleId = :vehicleId and d.status = com.example.transportservice.domain.DepartureStatus.SCHEDULED
              and d.departureAt < :arrivalAt and d.arrivalAt > :departureAt
            """)
    boolean vehicleBusy(UUID vehicleId, Instant departureAt, Instant arrivalAt);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select d from Departure d where d.id = :id")
    Optional<Departure> findForUpdate(UUID id);
}
