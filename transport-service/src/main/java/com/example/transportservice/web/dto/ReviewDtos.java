package com.example.transportservice.web.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ReviewDtos {
    private ReviewDtos() {}

    public record ReviewInput(Integer rating, String title, String content) {}

    public record AuthorReview(UUID id, UUID orderLegId, UUID routeId, int rating, String title, String content,
                               Instant createdAt, Instant updatedAt) {}

    public record PublicReview(UUID id, int rating, String title, String content, Instant createdAt, String label) {
        public static final String VERIFIED = "VERIFIED_TRAVELLER";
    }

    public record ReviewPage(List<PublicReview> items, long count, BigDecimal averageRating, int page, int size, int totalPages) {}

    public record LegReviewStatus(boolean eligible, AuthorReview review) {}
}
