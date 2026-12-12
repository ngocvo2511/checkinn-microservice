package com.example.tourservice.web.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ReviewDtos {
    private ReviewDtos() {}

    public record ReviewInput(Integer rating, String title, String content) {}

    public record AuthorReview(UUID id, UUID orderLegId, UUID tourId, int rating, String title, String content,
                               Instant createdAt, Instant updatedAt) {}

    public record PublicReview(UUID id, int rating, String title, String content, Instant createdAt, String label) {}

    public record LegReviewState(boolean eligible, AuthorReview review) {}

    public record ReviewPage(List<PublicReview> items, long count, Double averageRating, int page, int size, int totalPages) {}
}
