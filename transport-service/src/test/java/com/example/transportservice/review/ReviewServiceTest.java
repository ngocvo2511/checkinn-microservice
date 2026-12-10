package com.example.transportservice.review;

import com.example.transportservice.security.Actor;
import com.example.transportservice.service.ReviewRewardTasks;
import com.example.transportservice.service.ReviewService;
import com.example.transportservice.support.TransportDatabase;
import com.example.transportservice.support.TransportDatabase.Fixture;
import com.example.transportservice.web.ApiException;
import com.example.transportservice.web.dto.ReviewDtos.AuthorReview;
import com.example.transportservice.web.dto.ReviewDtos.ReviewInput;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Timestamp;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class ReviewServiceTest {

    private static final String TEXT = "A comfortable ride, on time and clean.";

    private TransportDatabase db;
    private ReviewService reviews;
    private UUID user;

    @BeforeEach
    void setUp() throws Exception {
        db = new TransportDatabase();
        reviews = new ReviewService(db.jdbc, new DataSourceTransactionManager(db.jdbc.getDataSource()),
                new ReviewRewardTasks(db.jdbc), db.clock);
        user = UUID.randomUUID();
    }

    private Actor actor(UUID id) {
        return new Actor(id, "CUSTOMER");
    }

    private UUID hold(Fixture trip, UUID owner, String status) {
        UUID leg = UUID.randomUUID();
        db.jdbc.update("""
                INSERT INTO seat_holds (id, departure_id, order_leg_id, owner_user_id, seat_codes, seat_count, unit_price, total_price,
                                        policy_code, policy_version, status, expires_at, confirmed_at, cancelled_at, cancel_initiator)
                VALUES (?, ?, ?, ?, 'A1', 1, 300000, 300000, 'BUS_STANDARD', 1, ?, ?, ?, ?, ?)
                """, UUID.randomUUID(), trip.departureId(), leg, owner, status, Timestamp.from(db.clock.instant()),
                Timestamp.from(db.clock.instant()), "CANCELLED".equals(status) ? Timestamp.from(db.clock.instant()) : null,
                "CANCELLED".equals(status) ? "GUEST" : null);
        return leg;
    }

    private static ReviewInput input() {
        return new ReviewInput(9, "Great", TEXT);
    }

    private int grantTasks() {
        return db.jdbc.queryForObject("SELECT count(*) FROM review_reward_tasks WHERE kind = 'GRANT' AND status = 'PENDING'", Integer.class);
    }

    private static ApiException failure(Runnable call) {
        return (ApiException) catchThrowable(call);
    }

    private static Throwable catchThrowable(Runnable call) {
        try {
            call.run();
            return null;
        } catch (Throwable t) {
            return t;
        }
    }

    @Test
    void finishedTripCreatesReviewAndGrantTaskTogether() {
        Fixture trip = db.departure("APPROVED", 300_000, Duration.ofDays(-1));
        UUID leg = hold(trip, user, "CONFIRMED");

        AuthorReview created = reviews.create(actor(user), leg, input());

        assertThat(created.orderLegId()).isEqualTo(leg);
        assertThat(created.routeId()).isEqualTo(trip.routeId());
        assertThat(grantTasks()).isEqualTo(1);
        assertThat(reviews.legStatus(actor(user), leg).eligible()).isFalse();
        assertThat(reviews.legStatus(actor(user), leg).review().id()).isEqualTo(created.id());
    }

    @Test
    void unfinishedTripIsForbiddenAndLeavesNoTask() {
        Fixture trip = db.departure("APPROVED", 300_000, Duration.ofHours(-2));
        UUID leg = hold(trip, user, "CONFIRMED");

        assertThat(failure(() -> reviews.create(actor(user), leg, input())).getStatus().value()).isEqualTo(403);
        assertThat(grantTasks()).isZero();
        assertThat(reviews.legStatus(actor(user), leg).eligible()).isFalse();
        db.clock.advance(Duration.ofHours(5));
        assertThat(reviews.legStatus(actor(user), leg).eligible()).isTrue();
    }

    @Test
    void cancelledHoldAndCancelledDepartureAreForbidden() {
        Fixture guestCancelled = db.departure("APPROVED", 300_000, Duration.ofDays(-1));
        UUID cancelledLeg = hold(guestCancelled, user, "CANCELLED");
        assertThat(failure(() -> reviews.create(actor(user), cancelledLeg, input())).getStatus().value()).isEqualTo(403);

        Fixture providerCancelled = db.departure("APPROVED", 300_000, Duration.ofDays(-1));
        UUID confirmedLeg = hold(providerCancelled, user, "CONFIRMED");
        db.jdbc.update("UPDATE departures SET status = 'CANCELLED' WHERE id = ?", providerCancelled.departureId());
        assertThat(failure(() -> reviews.create(actor(user), confirmedLeg, input())).getStatus().value()).isEqualTo(403);
        assertThat(grantTasks()).isZero();
    }

    @Test
    void otherOwnerAndUnknownLegAreRejected() {
        Fixture trip = db.departure("APPROVED", 300_000, Duration.ofDays(-1));
        UUID leg = hold(trip, user, "CONFIRMED");

        assertThat(failure(() -> reviews.create(actor(UUID.randomUUID()), leg, input())).getStatus().value()).isEqualTo(403);
        assertThat(failure(() -> reviews.legStatus(actor(UUID.randomUUID()), leg)).getStatus().value()).isEqualTo(403);
        assertThat(failure(() -> reviews.create(actor(user), UUID.randomUUID(), input())).getStatus().value()).isEqualTo(404);
        assertThat(failure(() -> reviews.legStatus(actor(user), UUID.randomUUID())).getStatus().value()).isEqualTo(404);
    }

    @Test
    void invalidInputIsRejected() {
        Fixture trip = db.departure("APPROVED", 300_000, Duration.ofDays(-1));
        UUID leg = hold(trip, user, "CONFIRMED");
        List<ReviewInput> bad = List.of(new ReviewInput(0, null, TEXT), new ReviewInput(11, null, TEXT), new ReviewInput(null, null, TEXT),
                new ReviewInput(5, null, "short"), new ReviewInput(5, null, "   "), new ReviewInput(5, null, "x".repeat(2001)),
                new ReviewInput(5, "t".repeat(121), TEXT));
        for (ReviewInput value : bad) {
            assertThat(failure(() -> reviews.create(actor(user), leg, value)).getStatus().value()).isEqualTo(400);
        }
        assertThat(grantTasks()).isZero();
    }

    @Test
    void duplicateIsConflict() {
        Fixture trip = db.departure("APPROVED", 300_000, Duration.ofDays(-1));
        UUID leg = hold(trip, user, "CONFIRMED");
        reviews.create(actor(user), leg, input());

        assertThat(failure(() -> reviews.create(actor(user), leg, input())).getStatus().value()).isEqualTo(409);
        assertThat(grantTasks()).isEqualTo(1);
    }

    @Test
    void concurrentCreatesYieldOneReviewAndConflictsForTheRest() throws Exception {
        Fixture trip = db.departure("APPROVED", 300_000, Duration.ofDays(-1));
        UUID leg = hold(trip, user, "CONFIRMED");
        int threads = 6;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                start.await();
                try {
                    reviews.create(actor(user), leg, input());
                    return 201;
                } catch (ApiException e) {
                    return e.getStatus().value();
                }
            }));
        }
        start.countDown();
        int created = 0, conflicts = 0;
        for (Future<Integer> f : results) {
            int code = f.get();
            if (code == 201) created++;
            else if (code == 409) conflicts++;
        }
        pool.shutdown();
        assertThat(created).isEqualTo(1);
        assertThat(conflicts).isEqualTo(threads - 1);
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM route_reviews WHERE order_leg_id = ?", Integer.class, leg)).isEqualTo(1);
        assertThat(grantTasks()).isEqualTo(1);
    }

    @Test
    void editKeepsRewardTasksAndOnlyTheAuthorMayEdit() {
        Fixture trip = db.departure("APPROVED", 300_000, Duration.ofDays(-1));
        UUID leg = hold(trip, user, "CONFIRMED");
        AuthorReview created = reviews.create(actor(user), leg, input());

        AuthorReview edited = reviews.update(actor(user), created.id(), new ReviewInput(4, null, "Changed my mind about it."));
        assertThat(edited.rating()).isEqualTo(4);
        assertThat(edited.createdAt()).isEqualTo(created.createdAt());
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM review_reward_tasks", Integer.class)).isEqualTo(1);

        Actor operator = new Actor(trip.operatorId(), Actor.OPERATOR_ROLE);
        assertThat(failure(() -> reviews.update(operator, created.id(), input())).getStatus().value()).isEqualTo(403);
        assertThat(failure(() -> reviews.update(new Actor(UUID.randomUUID(), "ADMIN"), created.id(), input())).getStatus().value()).isEqualTo(403);
        assertThat(failure(() -> reviews.update(actor(user), UUID.randomUUID(), input())).getStatus().value()).isEqualTo(404);
    }

    @Test
    void deleteByAuthorOrAdminWritesRevokeTask() {
        Fixture trip = db.departure("APPROVED", 300_000, Duration.ofDays(-1));
        UUID legA = hold(trip, user, "CONFIRMED");
        UUID other = UUID.randomUUID();
        UUID legB = hold(trip, other, "CONFIRMED");
        AuthorReview a = reviews.create(actor(user), legA, input());
        AuthorReview b = reviews.create(actor(other), legB, input());

        assertThat(failure(() -> reviews.delete(actor(UUID.randomUUID()), a.id())).getStatus().value()).isEqualTo(403);
        assertThat(failure(() -> reviews.delete(new Actor(trip.operatorId(), Actor.OPERATOR_ROLE), a.id())).getStatus().value()).isEqualTo(403);
        reviews.delete(actor(user), a.id());
        reviews.delete(new Actor(UUID.randomUUID(), "ADMIN"), b.id());

        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM review_reward_tasks WHERE kind = 'REVOKE'", Integer.class)).isEqualTo(2);
        assertThat(db.jdbc.queryForObject("SELECT user_id FROM review_reward_tasks WHERE kind = 'REVOKE' AND review_id = ?",
                UUID.class, b.id())).isEqualTo(other);
        assertThat(failure(() -> reviews.delete(actor(user), a.id())).getStatus().value()).isEqualTo(404);
        assertThat(reviews.create(actor(user), legA, input()).id()).isNotEqualTo(a.id());
    }

    @Test
    void publicListCountsAveragesAndHidesUnpublishedRoutes() {
        Fixture trip = db.departure("APPROVED", 300_000, Duration.ofDays(-1));
        for (int rating : new int[]{9, 8, 8}) {
            UUID u = UUID.randomUUID();
            reviews.create(actor(u), hold(trip, u, "CONFIRMED"), new ReviewInput(rating, null, TEXT));
            db.clock.advance(Duration.ofSeconds(1));
        }
        var page = reviews.publicReviews(trip.routeId(), 0, 2);
        assertThat(page.count()).isEqualTo(3);
        assertThat(page.averageRating()).isEqualByComparingTo("8.3");
        assertThat(page.items()).hasSize(2);
        assertThat(page.totalPages()).isEqualTo(2);
        assertThat(page.items().get(0).createdAt()).isAfterOrEqualTo(page.items().get(1).createdAt());

        assertThat(failure(() -> reviews.publicReviews(trip.routeId(), 0, 51)).getStatus().value()).isEqualTo(400);
        db.jdbc.update("UPDATE routes SET active = false WHERE id = ?", trip.routeId());
        assertThat(failure(() -> reviews.publicReviews(trip.routeId(), 0, 10)).getStatus().value()).isEqualTo(404);
        Fixture pending = db.departure("PENDING_APPROVAL", 300_000, Duration.ofDays(-1));
        assertThat(failure(() -> reviews.publicReviews(pending.routeId(), 0, 10)).getStatus().value()).isEqualTo(404);
        assertThat(failure(() -> reviews.publicReviews(UUID.randomUUID(), 0, 10)).getStatus().value()).isEqualTo(404);
    }

    @Test
    void operatorPreviewShowsUnpublishedRoutesToOwnerAndAdminOnly() {
        Fixture trip = db.departure("PENDING_APPROVAL", 300_000, Duration.ofDays(-1));
        var owner = new Actor(trip.operatorId(), Actor.OPERATOR_ROLE);
        assertThat(reviews.operatorReviews(owner, trip.routeId(), 0, 10).count()).isZero();
        assertThat(reviews.operatorReviews(owner, trip.routeId(), 0, 10).averageRating()).isNull();
        assertThat(reviews.operatorReviews(new Actor(UUID.randomUUID(), "ADMIN"), trip.routeId(), 0, 10).count()).isZero();
        assertThat(failure(() -> reviews.operatorReviews(new Actor(UUID.randomUUID(), Actor.OPERATOR_ROLE), trip.routeId(), 0, 10))
                .getStatus().value()).isEqualTo(403);
        assertThat(failure(() -> reviews.operatorReviews(owner, UUID.randomUUID(), 0, 10)).getStatus().value()).isEqualTo(404);
    }

    @Test
    void migrationEnforcesRatingRangeAndOneReviewPerLeg() {
        Fixture trip = db.departure("APPROVED", 300_000, Duration.ofDays(-1));
        UUID leg = UUID.randomUUID();
        String sql = """
                INSERT INTO route_reviews (id, route_id, departure_id, order_leg_id, author_user_id, rating, content, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'long enough text', now(), now())
                """;
        assertThatThrownBy(() -> db.jdbc.update(sql, UUID.randomUUID(), trip.routeId(), trip.departureId(), leg, user, 11))
                .hasMessageContaining("rating");
        db.jdbc.update(sql, UUID.randomUUID(), trip.routeId(), trip.departureId(), leg, user, 10);
        assertThatThrownBy(() -> db.jdbc.update(sql, UUID.randomUUID(), trip.routeId(), trip.departureId(), leg, user, 5))
                .hasMessageContaining("uq_route_reviews_order_leg");
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM pg_indexes WHERE indexname = 'route_reviews_route_created'", Integer.class)).isEqualTo(1);
    }
}
