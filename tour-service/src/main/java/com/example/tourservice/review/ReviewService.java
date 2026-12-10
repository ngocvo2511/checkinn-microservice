package com.example.tourservice.review;

import com.example.tourservice.config.TourProperties;
import com.example.tourservice.security.Actor;
import com.example.tourservice.web.ApiException;
import com.example.tourservice.web.dto.ReviewDtos.AuthorReview;
import com.example.tourservice.web.dto.ReviewDtos.LegReviewState;
import com.example.tourservice.web.dto.ReviewDtos.PublicReview;
import com.example.tourservice.web.dto.ReviewDtos.ReviewInput;
import com.example.tourservice.web.dto.ReviewDtos.ReviewPage;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Reviews hang off the confirmed hold of an order leg. A tour has ended at 00:00 on the day after its last day
 * (start_date + duration_days) in the service zone; the hold is locked FOR SHARE during the insert so a
 * concurrent cancellation cannot slip in between the eligibility check and the review.
 */
@Service
@RequiredArgsConstructor
public class ReviewService {

    static final String LABEL = "VERIFIED_TRAVELLER";
    private static final int MAX_PAGE_SIZE = 50;

    private static final RowMapper<AuthorReview> AUTHOR_REVIEW = (rs, i) -> new AuthorReview(rs.getObject("id", UUID.class),
            rs.getObject("order_leg_id", UUID.class), rs.getObject("tour_id", UUID.class), rs.getInt("rating"),
            rs.getString("title"), rs.getString("content"), rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant());

    private record Leg(UUID holdId, UUID ownerId, String holdStatus, String departureStatus, LocalDate startDate,
                       UUID tourId, int durationDays) {}

    private final JdbcTemplate jdbc;
    private final ReviewRewardTasks rewardTasks;
    private final TourProperties properties;
    private final Clock clock;

    @Transactional
    public AuthorReview create(Actor actor, UUID orderLegId, ReviewInput input) {
        Leg leg = ownedLeg(actor, orderLegId, true);
        ReviewInput clean = validate(input);
        requireReviewable(leg);
        Instant now = Instant.now(clock);
        UUID id = UUID.randomUUID();
        List<AuthorReview> created = jdbc.query("""
                INSERT INTO tour_reviews (id, order_leg_id, hold_id, tour_id, author_user_id, rating, title, content, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (order_leg_id) DO NOTHING
                RETURNING id, order_leg_id, tour_id, rating, title, content, created_at, updated_at
                """, AUTHOR_REVIEW, id, orderLegId, leg.holdId(), leg.tourId(), actor.id(), clean.rating(), clean.title(),
                clean.content(), Timestamp.from(now), Timestamp.from(now));
        if (created.isEmpty()) throw ApiException.conflict("REVIEW_EXISTS", "This trip has already been reviewed");
        rewardTasks.enqueue(ReviewRewardKind.GRANT, id, orderLegId, actor.id(), now);
        return created.getFirst();
    }

    @Transactional(readOnly = true)
    public LegReviewState forLeg(Actor actor, UUID orderLegId) {
        Leg leg = ownedLeg(actor, orderLegId, false);
        List<AuthorReview> existing = jdbc.query("""
                SELECT id, order_leg_id, tour_id, rating, title, content, created_at, updated_at
                FROM tour_reviews WHERE order_leg_id = ?""", AUTHOR_REVIEW, orderLegId);
        AuthorReview review = existing.isEmpty() ? null : existing.getFirst();
        return new LegReviewState(review == null && reviewable(leg), review);
    }

    @Transactional
    public AuthorReview update(Actor actor, UUID reviewId, ReviewInput input) {
        UUID author = authorOf(reviewId);
        if (!actor.id().equals(author)) throw ApiException.forbidden();
        ReviewInput clean = validate(input);
        List<AuthorReview> updated = jdbc.query("""
                UPDATE tour_reviews SET rating = ?, title = ?, content = ?, updated_at = ?
                WHERE id = ?
                RETURNING id, order_leg_id, tour_id, rating, title, content, created_at, updated_at
                """, AUTHOR_REVIEW, clean.rating(), clean.title(), clean.content(), Timestamp.from(Instant.now(clock)), reviewId);
        if (updated.isEmpty()) throw ApiException.notFound();
        return updated.getFirst();
    }

    @Transactional
    public void delete(Actor actor, UUID reviewId) {
        UUID author = authorOf(reviewId);
        if (!actor.admin() && !actor.id().equals(author)) throw ApiException.forbidden();
        UUID legId = jdbc.query("DELETE FROM tour_reviews WHERE id = ? RETURNING order_leg_id",
                (rs, i) -> rs.getObject(1, UUID.class), reviewId).stream().findFirst().orElseThrow(ApiException::notFound);
        rewardTasks.enqueue(ReviewRewardKind.REVOKE, reviewId, legId, author, Instant.now(clock));
    }

    @Transactional(readOnly = true)
    public ReviewPage publicReviews(UUID tourId, int page, int size) {
        TourRef tour = tour(tourId);
        if (!tour.listed()) throw ApiException.notFound();
        return page(tourId, page, size);
    }

    @Transactional(readOnly = true)
    public ReviewPage operatorReviews(Actor actor, UUID tourId, int page, int size) {
        TourRef tour = tour(tourId);
        if (!actor.admin() && !actor.id().equals(tour.operatorId())) throw ApiException.forbidden();
        return page(tourId, page, size);
    }

    private record TourRef(UUID operatorId, boolean listed) {}

    private TourRef tour(UUID tourId) {
        return jdbc.query("SELECT operator_id, status = 'APPROVED' AND active FROM tours WHERE id = ?",
                (rs, i) -> new TourRef(rs.getObject(1, UUID.class), rs.getBoolean(2)), tourId)
                .stream().findFirst().orElseThrow(ApiException::notFound);
    }

    private ReviewPage page(UUID tourId, int page, int size) {
        if (page < 0) throw ApiException.invalid("page", "page must not be negative");
        if (size < 1 || size > MAX_PAGE_SIZE) throw ApiException.invalid("size", "size is out of range");
        record Stats(long count, Double average) {}
        Stats stats = jdbc.queryForObject("SELECT count(*), round(avg(rating)::numeric, 1) FROM tour_reviews WHERE tour_id = ?",
                (rs, i) -> new Stats(rs.getLong(1), rs.getBigDecimal(2) == null ? null : rs.getBigDecimal(2).doubleValue()), tourId);
        List<PublicReview> items = jdbc.query("""
                SELECT id, rating, title, content, created_at FROM tour_reviews
                WHERE tour_id = ? ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?
                """, (rs, i) -> new PublicReview(rs.getObject(1, UUID.class), rs.getInt(2), rs.getString(3), rs.getString(4),
                rs.getTimestamp(5).toInstant(), LABEL), tourId, size, (long) page * size);
        int totalPages = (int) ((stats.count() + size - 1) / size);
        return new ReviewPage(items, stats.count(), stats.average(), page, size, totalPages);
    }

    private UUID authorOf(UUID reviewId) {
        return jdbc.query("SELECT author_user_id FROM tour_reviews WHERE id = ?", (rs, i) -> rs.getObject(1, UUID.class), reviewId)
                .stream().findFirst().orElseThrow(ApiException::notFound);
    }

    private Leg ownedLeg(Actor actor, UUID orderLegId, boolean lock) {
        String sql = """
                SELECT h.id, h.owner_user_id, h.status, d.status, d.start_date, t.id, t.duration_days
                FROM tour_holds h
                JOIN tour_departures d ON d.id = h.departure_id
                JOIN tours t ON t.id = d.tour_id
                WHERE h.order_leg_id = ?
                ORDER BY (h.status = 'CONFIRMED') DESC, h.created_at
                LIMIT 1""" + (lock ? " FOR SHARE OF h" : "");
        Leg leg = jdbc.query(sql, (rs, i) -> new Leg(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getString(4), rs.getDate(5).toLocalDate(), rs.getObject(6, UUID.class), rs.getInt(7)), orderLegId)
                .stream().findFirst().orElseThrow(ApiException::notFound);
        if (!actor.id().equals(leg.ownerId())) throw ApiException.forbidden();
        return leg;
    }

    private void requireReviewable(Leg leg) {
        if (!reviewable(leg)) throw ApiException.forbidden();
    }

    private boolean reviewable(Leg leg) {
        if (!"CONFIRMED".equals(leg.holdStatus()) || "CANCELLED".equals(leg.departureStatus())) return false;
        Instant ended = leg.startDate().plusDays(leg.durationDays()).atStartOfDay(properties.zone()).toInstant();
        return !Instant.now(clock).isBefore(ended);
    }

    private static ReviewInput validate(ReviewInput input) {
        if (input == null) throw ApiException.badRequest("A review is required");
        if (input.rating() == null || input.rating() < 1 || input.rating() > 10) {
            throw ApiException.invalid("rating", "rating must be between 1 and 10");
        }
        String content = input.content() == null ? "" : input.content().trim();
        if (content.length() < 10 || content.length() > 2000) {
            throw ApiException.invalid("content", "content must be 10 to 2000 characters");
        }
        String title = input.title() == null || input.title().isBlank() ? null : input.title().trim();
        if (title != null && title.length() > 120) throw ApiException.invalid("title", "title must be at most 120 characters");
        return new ReviewInput(input.rating(), title, content);
    }
}
