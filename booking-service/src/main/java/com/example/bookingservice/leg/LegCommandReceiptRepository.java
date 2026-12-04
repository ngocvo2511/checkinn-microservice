package com.example.bookingservice.leg;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface LegCommandReceiptRepository extends JpaRepository<LegCommandReceipt, UUID> {

    @Query(value = "select cast(pg_advisory_xact_lock(hashtextextended(cast(?1 as text), 0)) as text)", nativeQuery = true)
    String lockCommand(String key);
}
