package com.example.userservice.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import java.time.LocalDateTime;

@Entity
@Table(name = "otp_issue_log")
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class OtpIssueLog {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "email_hash", nullable = false, length = 64)
    private String emailHash;

    @Column(name = "issued_at", nullable = false)
    private LocalDateTime issuedAt;

    public OtpIssueLog(String emailHash, LocalDateTime issuedAt) {
        this.emailHash = emailHash;
        this.issuedAt = issuedAt;
    }
}
