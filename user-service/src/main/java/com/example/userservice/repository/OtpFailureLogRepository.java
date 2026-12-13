package com.example.userservice.repository;

import com.example.userservice.model.OtpFailureLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.LocalDateTime;
import java.util.List;

public interface OtpFailureLogRepository extends JpaRepository<OtpFailureLog, Long> {
    List<OtpFailureLog> findByEmailHashAndFailedAtAfterOrderByFailedAtAsc(String emailHash, LocalDateTime after);

    @Modifying
    @Query("delete from OtpFailureLog l where l.failedAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") LocalDateTime cutoff);
}
