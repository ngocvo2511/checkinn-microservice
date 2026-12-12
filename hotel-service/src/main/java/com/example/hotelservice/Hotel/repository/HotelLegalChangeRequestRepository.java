package com.example.hotelservice.Hotel.repository;

import com.example.hotelservice.Hotel.entity.HotelLegalChangeRequest;
import com.example.hotelservice.Hotel.enums.LegalChangeStatus;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

import java.util.*;

public interface HotelLegalChangeRequestRepository extends JpaRepository<HotelLegalChangeRequest, UUID> {
    Optional<HotelLegalChangeRequest> findByHotelIdAndStatus(UUID hotelId, LegalChangeStatus status);
    List<HotelLegalChangeRequest> findByHotelIdOrderByCreatedAtDesc(UUID hotelId);
    List<HotelLegalChangeRequest> findByStatusOrderByCreatedAtAsc(LegalChangeStatus status);
    @Query("select r.hotelId from HotelLegalChangeRequest r where r.id=:id")
    Optional<UUID> hotelIdFor(@Param("id") UUID id);
    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from HotelLegalChangeRequest r where r.id=:id")
    Optional<HotelLegalChangeRequest> findForUpdate(@Param("id") UUID id);
}
