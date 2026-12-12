package com.example.userservice.repository;

import com.example.userservice.model.OtpIssueLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.LocalDateTime;
import java.util.List;

public interface OtpIssueLogRepository extends JpaRepository<OtpIssueLog, Long> {
    List<OtpIssueLog> findByEmailHashAndIssuedAtAfterOrderByIssuedAtAsc(String emailHash, LocalDateTime after);

    // Serialises limit checks per email so parallel requests cannot all pass the check before any logs a row.
    @Query(value = "select 1 from (select pg_advisory_xact_lock(hashtext(:emailHash))) t", nativeQuery = true)
    int lockEmail(@Param("emailHash") String emailHash);

    @Modifying
    @Query("delete from OtpIssueLog l where l.issuedAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") LocalDateTime cutoff);
}
