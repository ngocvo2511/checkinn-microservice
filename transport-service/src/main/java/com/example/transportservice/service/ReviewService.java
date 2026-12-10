package com.example.transportservice.service;

import com.example.transportservice.domain.DepartureStatus;
import com.example.transportservice.security.Actor;
import com.example.transportservice.service.ReviewRewardTasks.Kind;
import com.example.transportservice.web.ApiException;
import com.example.transportservice.web.dto.ReviewDtos.AuthorReview;
import com.example.transportservice.web.dto.ReviewDtos.LegReviewStatus;
import com.example.transportservice.web.dto.ReviewDtos.PublicReview;
import com.example.transportservice.web.dto.ReviewDtos.ReviewInput;
import com.example.transportservice.web.dto.ReviewDtos.ReviewPage;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class ReviewService {

    static final int MAX_PAGE_SIZE = 50;
    private static final String AUTHOR_COLUMNS = "id, order_leg_id, route_id, rating, title, content, created_at, updated_at";
    private static final RowMapper<AuthorReview> AUTHOR_MAPPER = (rs, n) -> new AuthorReview(rs.getObject("id", UUID.class),
            rs.getObject("order_leg_id", UUID.class), rs.getObject("route_id", UUID.class), rs.getInt("rating"),
            rs.getString("title"), rs.getString("content"), rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant());
    private static final RowMapper<PublicReview> PUBLIC_MAPPER = (rs, n) -> new PublicReview(rs.getObject("id", UUID.class),
            rs.getInt("rating"), rs.getString("title"), rs.getString("content"), rs.getTimestamp("created_at").toInstant(),
            PublicReview.VERIFIED);

    private record Leg(UUID holdId, UUID ownerId, String holdStatus, UUID departureId, UUID routeId, String departureStatus,
                       Instant arrivalAt) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ReviewRewardTasks tasks;
    private final Clock clock;

    public ReviewService(JdbcTemplate jdbc, PlatformTransactionManager txManager, ReviewRewardTasks tasks, Clock clock) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(txManager);
        this.tasks = tasks;
        this.clock = clock;
    }

    public AuthorReview create(Actor actor, UUID orderLegId, ReviewInput input) {
        Valid valid = validate(input);
        try {
            return tx.execute(status -> insert(actor, orderLegId, valid));
        } catch (DuplicateKeyException concurrent) {
            throw duplicate();
        }
    }

    private AuthorReview insert(Actor actor, UUID orderLegId, Valid valid) {
        Leg leg = loadOwnedLeg(orderLegId, actor.id(), true);
        requireEligible(leg);
        if (reviewOf(orderLegId) != null) throw duplicate();
        Instant now = Instant.now(clock);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO route_reviews (id, route_id, departure_id, order_leg_id, author_user_id, rating, title, content, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, leg.routeId(), leg.departureId(), orderLegId, actor.id(), valid.rating(), valid.title(), valid.content(),
                Timestamp.from(now), Timestamp.from(now));
        tasks.enqueue(Kind.GRANT, id, orderLegId, actor.id(), now);
        return new AuthorReview(id, orderLegId, leg.routeId(), valid.rating(), valid.title(), valid.content(), now, now);
    }

    @Transactional(readOnly = true)
    public LegReviewStatus legStatus(Actor actor, UUID orderLegId) {
        Leg leg = loadOwnedLeg(orderLegId, actor.id(), false);
        AuthorReview existing = reviewOf(orderLegId);
        return new LegReviewStatus(existing == null && isEligible(leg), existing);
    }

    @Transactional
    public AuthorReview update(Actor actor, UUID reviewId, ReviewInput input) {
        Valid valid = validate(input);
        UUID author = authorOf(reviewId);
        if (!actor.id().equals(author)) throw ApiException.forbidden();
        Instant now = Instant.now(clock);
        jdbc.update("UPDATE route_reviews SET rating = ?, title = ?, content = ?, updated_at = ? WHERE id = ?",
                valid.rating(), valid.title(), valid.content(), Timestamp.from(now), reviewId);
        return jdbc.queryForObject("SELECT " + AUTHOR_COLUMNS + " FROM route_reviews WHERE id = ?", AUTHOR_MAPPER, reviewId);
    }

    @Transactional
    public void delete(Actor actor, UUID reviewId) {
        UUID author = authorOf(reviewId);
        if (!actor.admin() && !actor.id().equals(author)) throw ApiException.forbidden();
        UUID legId = jdbc.queryForObject("SELECT order_leg_id FROM route_reviews WHERE id = ?", UUID.class, reviewId);
        jdbc.update("DELETE FROM route_reviews WHERE id = ?", reviewId);
        tasks.enqueue(Kind.REVOKE, reviewId, legId, author, Instant.now(clock));
    }

    @Transactional(readOnly = true)
    public ReviewPage publicReviews(UUID routeId, int page, int size) {
        Boolean visible = jdbc.query("SELECT status = 'APPROVED' AND active FROM routes WHERE id = ?",
                rs -> rs.next() ? rs.getBoolean(1) : null, routeId);
        if (!Boolean.TRUE.equals(visible)) throw ApiException.notFound();
        return page(routeId, page, size);
    }

    @Transactional(readOnly = true)
    public ReviewPage operatorReviews(Actor actor, UUID routeId, int page, int size) {
        UUID operator = jdbc.query("SELECT operator_id FROM routes WHERE id = ?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, routeId);
        if (operator == null) throw ApiException.notFound();
        actor.requireOwnerOrAdmin(operator);
        return page(routeId, page, size);
    }

    private ReviewPage page(UUID routeId, int page, int size) {
        if (page < 0) throw ApiException.invalid("page", "page must not be negative");
        if (size < 1 || size > MAX_PAGE_SIZE) throw ApiException.invalid("size", "size is out of range");
        long count = jdbc.queryForObject("SELECT count(*) FROM route_reviews WHERE route_id = ?", Long.class, routeId);
        BigDecimal average = count == 0 ? null : jdbc.queryForObject(
                "SELECT round(avg(rating)::numeric, 1) FROM route_reviews WHERE route_id = ?", BigDecimal.class, routeId);
        List<PublicReview> items = jdbc.query("""
                SELECT id, rating, title, content, created_at FROM route_reviews WHERE route_id = ?
                ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?
                """, PUBLIC_MAPPER, routeId, size, (long) page * size);
        return new ReviewPage(items, count, average, page, size, (int) ((count + size - 1) / size));
    }

    private UUID authorOf(UUID reviewId) {
        UUID author = jdbc.query("SELECT author_user_id FROM route_reviews WHERE id = ?",
                rs -> rs.next() ? rs.getObject(1, UUID.class) : null, reviewId);
        if (author == null) throw ApiException.notFound();
        return author;
    }

    private AuthorReview reviewOf(UUID orderLegId) {
        return jdbc.query("SELECT " + AUTHOR_COLUMNS + " FROM route_reviews WHERE order_leg_id = ?", AUTHOR_MAPPER, orderLegId)
                .stream().findFirst().orElse(null);
    }

    /** The share lock keeps a concurrent cancellation from changing the hold between the eligibility check and the insert. */
    private Leg loadOwnedLeg(UUID orderLegId, UUID userId, boolean lock) {
        String sql = """
                SELECT h.id, h.owner_user_id, h.status, h.departure_id, d.route_id, d.status AS departure_status, d.arrival_at
                FROM seat_holds h JOIN departures d ON d.id = h.departure_id
                WHERE h.order_leg_id = ?
                ORDER BY (h.status = 'CONFIRMED') DESC, h.created_at DESC LIMIT 1
                """ + (lock ? " FOR SHARE OF h" : "");
        Leg leg = jdbc.query(sql, rs -> rs.next() ? new Leg(rs.getObject("id", UUID.class), rs.getObject("owner_user_id", UUID.class),
                rs.getString("status"), rs.getObject("departure_id", UUID.class), rs.getObject("route_id", UUID.class),
                rs.getString("departure_status"), rs.getTimestamp("arrival_at").toInstant()) : null, orderLegId);
        if (leg == null) throw ApiException.notFound();
        if (!leg.ownerId().equals(userId)) throw ApiException.forbidden();
        return leg;
    }

    private boolean isEligible(Leg leg) {
        return "CONFIRMED".equals(leg.holdStatus()) && !DepartureStatus.CANCELLED.name().equals(leg.departureStatus())
                && !Instant.now(clock).isBefore(leg.arrivalAt());
    }

    private void requireEligible(Leg leg) {
        if (!isEligible(leg)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "REVIEW_NOT_ALLOWED", "This trip cannot be reviewed", null);
        }
    }

    private static ApiException duplicate() {
        return ApiException.conflict("REVIEW_ALREADY_EXISTS", "You have already reviewed this trip");
    }

    private record Valid(int rating, String title, String content) {}

    private static Valid validate(ReviewInput input) {
        if (input == null) throw ApiException.badRequest("A review is required");
        if (input.rating() == null || input.rating() < 1 || input.rating() > 10) {
            throw ApiException.invalid("rating", "rating must be between 1 and 10");
        }
        String title = Text.optional(input.title(), "title", 120);
        String content = Text.required(input.content(), "content", 2000);
        if (content.length() < 10) throw ApiException.invalid("content", "content must be at least 10 characters");
        return new Valid(input.rating(), title, content);
    }
}
