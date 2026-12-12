package com.example.userservice.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import java.time.LocalDateTime;

@Entity
@Table(name = "otp_failure_log")
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class OtpFailureLog {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "email_hash", nullable = false, length = 64)
    private String emailHash;

    @Column(name = "failed_at", nullable = false)
    private LocalDateTime failedAt;

    public OtpFailureLog(String emailHash, LocalDateTime failedAt) {
        this.emailHash = emailHash;
        this.failedAt = failedAt;
    }
}
