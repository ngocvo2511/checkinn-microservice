package com.example.hotelservice.Review.reward;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "review_reward_tasks", uniqueConstraints = @UniqueConstraint(columnNames = {"review_id", "kind"}))
@Getter
@Setter
@NoArgsConstructor
public class ReviewRewardTask implements org.springframework.data.domain.Persistable<UUID> {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private ReviewRewardKind kind;

    @Column(name = "review_id", nullable = false)
    private UUID reviewId;

    @Column(name = "booking_id", nullable = false)
    private UUID bookingId;

    @Column(name = "guest_id", nullable = false)
    private UUID guestId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ReviewRewardStatus status;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "last_error", length = 64)
    private String lastError;

    @Column(length = 24)
    private String outcome;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Transient
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private boolean fresh;

    @Override
    public boolean isNew() {
        return fresh;
    }

    @PostLoad
    @PostPersist
    void markStored() {
        fresh = false;
    }

    public static ReviewRewardTask pending(ReviewRewardKind kind, UUID reviewId, UUID bookingId, UUID guestId, Instant now) {
        ReviewRewardTask task = new ReviewRewardTask();
        task.id = UUID.randomUUID();
        task.kind = kind;
        task.reviewId = reviewId;
        task.bookingId = bookingId;
        task.guestId = guestId;
        task.status = ReviewRewardStatus.PENDING;
        task.nextAttemptAt = now;
        task.createdAt = now;
        task.updatedAt = now;
        task.fresh = true;
        return task;
    }
}
