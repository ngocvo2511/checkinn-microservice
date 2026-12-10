package com.example.tourservice.review;

import com.example.tourservice.security.Actor;
import com.example.tourservice.support.MutableClock;
import com.example.tourservice.support.TourDatabase;
import com.example.tourservice.support.TourDatabase.Fixture;
import com.example.tourservice.web.ApiException;
import com.example.tourservice.web.dto.ReviewDtos.AuthorReview;
import com.example.tourservice.web.dto.ReviewDtos.ReviewInput;
import com.example.tourservice.web.dto.ReviewDtos.ReviewPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Date;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers(disabledWithoutDocker = true)
class ReviewServiceIntegrationTest {

    private static final String BODY = "A wonderful trip with a great guide";
    private static final ReviewInput VALID = new ReviewInput(9, "Great", BODY);

    private TourDatabase db;
    private MutableClock clock;
    private ReviewService service;

    @BeforeEach
    void setUp() {
        db = new TourDatabase();
        clock = new MutableClock(Instant.parse("2027-03-10T03:00:00Z"));
        service = new ReviewService(db.jdbc, new ReviewRewardTasks(db.jdbc), db.properties, clock);
    }

    private record Leg(UUID legId, UUID owner, Fixture fixture, UUID holdId) {}

    private Leg leg(String holdStatus, String departureStatus, LocalDate start) {
        Fixture fixture = db.departure("APPROVED", "TOUR_FLEX", 1_000_000, 10, 1, 20, 10);
        UUID departure = fixture.departureId();
        // The fixture's start is relative to the fixed fixture clock; reviews tests pin their own dates.
        db.jdbc.update("UPDATE tour_departures SET start_date = ?, cutoff_date = ?, status = ? WHERE id = ?",
                Date.valueOf(start), Date.valueOf(start.minusDays(5)), departureStatus, departure);
        UUID owner = UUID.randomUUID(), legId = UUID.randomUUID(), hold = UUID.randomUUID();
        db.jdbc.update("""
                INSERT INTO tour_holds (id, departure_id, order_leg_id, owner_user_id, slots, unit_price, total_price, policy_code,
                                        policy_version, status, expires_at)
                VALUES (?, ?, ?, ?, 1, 1000000, 1000000, 'TOUR_FLEX', 1, ?, now())
                """, hold, departure, legId, owner, holdStatus);
        return new Leg(legId, owner, fixture, hold);
    }

    private static Actor user(UUID id) {
        return new Actor(id, "CUSTOMER");
    }

    private ApiException failure(Runnable call) {
        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(call::run);
        assertThat(thrown).isInstanceOf(ApiException.class);
        return (ApiException) thrown;
    }

    private long tasks(String kind) {
        return db.jdbc.queryForObject("SELECT count(*) FROM review_reward_tasks WHERE kind = ?", Long.class, kind);
    }

    private Leg finished() {
        return leg("CONFIRMED", "GUARANTEED", LocalDate.of(2027, 3, 1));
    }

    @Test
    void migrationCreatesReviewTables() {
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM information_schema.tables WHERE table_name IN ('tour_reviews','review_reward_tasks')",
                Long.class)).isEqualTo(2);
    }

    @Test
    void ownerReviewsFinishedTourAndGrantTaskIsWrittenWithIt() {
        Leg leg = finished();
        AuthorReview review = db.inTx(() -> service.create(user(leg.owner()), leg.legId(), VALID));
        assertThat(review.rating()).isEqualTo(9);
        assertThat(review.orderLegId()).isEqualTo(leg.legId());
        assertThat(review.tourId()).isEqualTo(leg.fixture().tourId());
        assertThat(tasks("GRANT")).isEqualTo(1);
        var state = service.forLeg(user(leg.owner()), leg.legId());
        assertThat(state.eligible()).isFalse();
        assertThat(state.review().id()).isEqualTo(review.id());
    }

    @Test
    void contentIsTrimmedAndBlankTitleBecomesNull() {
        Leg leg = finished();
        AuthorReview review = db.inTx(() -> service.create(user(leg.owner()), leg.legId(), new ReviewInput(1, "   ", "  " + BODY + "  ")));
        assertThat(review.title()).isNull();
        assertThat(review.content()).isEqualTo(BODY);
    }

    @Test
    void unfinishedTourIsForbiddenAndNotEligible() {
        Leg leg = leg("CONFIRMED", "GUARANTEED", LocalDate.of(2027, 3, 9));
        assertThat(failure(() -> db.inTx(() -> service.create(user(leg.owner()), leg.legId(), VALID))).getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(service.forLeg(user(leg.owner()), leg.legId()).eligible()).isFalse();
        assertThat(tasks("GRANT")).isZero();
    }

    @Test
    void boundaryIsMidnightOfTheEndDayInHoChiMinh() {
        // 2-day tour starting 2027-03-08 ends at 2027-03-10T00:00+07 = 2027-03-09T17:00Z.
        Leg leg = leg("CONFIRMED", "GUARANTEED", LocalDate.of(2027, 3, 8));
        Instant end = Instant.parse("2027-03-09T17:00:00Z");
        MutableClock boundary = new MutableClock(end.minusSeconds(1));
        ReviewService atBoundary = new ReviewService(db.jdbc, new ReviewRewardTasks(db.jdbc), db.properties, boundary);
        assertThat(failure(() -> db.inTx(() -> atBoundary.create(user(leg.owner()), leg.legId(), VALID))).getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        boundary.advance(Duration.ofSeconds(1));
        assertThat(db.inTx(() -> atBoundary.create(user(leg.owner()), leg.legId(), VALID)).rating()).isEqualTo(9);
    }

    @Test
    void cancelledHoldsAreNeverEligibleForAnyInitiator() {
        for (String initiator : List.of("GUEST", "COMPENSATION", "PROVIDER")) {
            Leg leg = leg("CANCELLED", "GUARANTEED", LocalDate.of(2027, 3, 1));
            db.jdbc.update("UPDATE tour_holds SET cancel_initiator = ? WHERE id = ?", initiator, leg.holdId());
            assertThat(failure(() -> db.inTx(() -> service.create(user(leg.owner()), leg.legId(), VALID))).getStatus())
                    .isEqualTo(HttpStatus.FORBIDDEN);
        }
        Leg cancelledDeparture = leg("CONFIRMED", "CANCELLED", LocalDate.of(2027, 3, 1));
        assertThat(failure(() -> db.inTx(() -> service.create(user(cancelledDeparture.owner()), cancelledDeparture.legId(), VALID))).getStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);
        Leg heldOnly = leg("HELD", "OPEN", LocalDate.of(2027, 3, 1));
        assertThat(failure(() -> db.inTx(() -> service.create(user(heldOnly.owner()), heldOnly.legId(), VALID))).getStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void otherUsersAndUnknownLegsAreRejected() {
        Leg leg = finished();
        assertThat(failure(() -> db.inTx(() -> service.create(user(UUID.randomUUID()), leg.legId(), VALID))).getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(failure(() -> service.forLeg(user(UUID.randomUUID()), leg.legId())).getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(failure(() -> db.inTx(() -> service.create(user(leg.owner()), UUID.randomUUID(), VALID))).getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(failure(() -> service.forLeg(user(leg.owner()), UUID.randomUUID())).getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void invalidInputIsRejected() {
        Leg leg = finished();
        List<ReviewInput> bad = List.of(new ReviewInput(0, null, BODY), new ReviewInput(11, null, BODY), new ReviewInput(null, null, BODY),
                new ReviewInput(5, null, "short"), new ReviewInput(5, null, "         x         "), new ReviewInput(5, null, null),
                new ReviewInput(5, null, "x".repeat(2001)), new ReviewInput(5, "t".repeat(121), BODY));
        for (ReviewInput input : bad) {
            assertThat(failure(() -> db.inTx(() -> service.create(user(leg.owner()), leg.legId(), input))).getStatus())
                    .as(String.valueOf(input.rating())).isEqualTo(HttpStatus.BAD_REQUEST);
        }
        assertThat(failure(() -> db.inTx(() -> service.create(user(leg.owner()), leg.legId(), null))).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(db.inTx(() -> service.create(user(leg.owner()), leg.legId(), new ReviewInput(10, "t".repeat(120), "x".repeat(2000)))).rating()).isEqualTo(10);
    }

    @Test
    void duplicateIsConflict() {
        Leg leg = finished();
        db.inTx(() -> service.create(user(leg.owner()), leg.legId(), VALID));
        assertThat(failure(() -> db.inTx(() -> service.create(user(leg.owner()), leg.legId(), VALID))).getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(tasks("GRANT")).isEqualTo(1);
    }

    @Test
    void concurrentDuplicatesCreateExactlyOneReviewAndOneTask() throws Exception {
        Leg leg = finished();
        int callers = 6;
        var pool = Executors.newFixedThreadPool(callers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<HttpStatus>> results = new ArrayList<>();
        for (int i = 0; i < callers; i++) {
            results.add(pool.submit(() -> {
                start.await();
                try {
                    db.inTx(() -> service.create(user(leg.owner()), leg.legId(), VALID));
                    return HttpStatus.CREATED;
                } catch (ApiException ex) {
                    return ex.getStatus();
                }
            }));
        }
        start.countDown();
        List<HttpStatus> statuses = new ArrayList<>();
        for (Future<HttpStatus> f : results) statuses.add(f.get());
        pool.shutdown();
        assertThat(statuses.stream().filter(s -> s == HttpStatus.CREATED)).hasSize(1);
        assertThat(statuses.stream().filter(s -> s == HttpStatus.CONFLICT)).hasSize(callers - 1);
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM tour_reviews", Long.class)).isEqualTo(1);
        assertThat(tasks("GRANT")).isEqualTo(1);
    }

    @Test
    void onlyTheAuthorEditsAndEditDoesNotGrantAgain() {
        Leg leg = finished();
        AuthorReview review = db.inTx(() -> service.create(user(leg.owner()), leg.legId(), VALID));
        AuthorReview edited = db.inTx(() -> service.update(user(leg.owner()), review.id(), new ReviewInput(3, "Meh", "Changed my mind later")));
        assertThat(edited.rating()).isEqualTo(3);
        assertThat(edited.content()).isEqualTo("Changed my mind later");
        assertThat(tasks("GRANT")).isEqualTo(1);
        assertThat(failure(() -> service.update(user(UUID.randomUUID()), review.id(), VALID)).getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(failure(() -> service.update(new Actor(leg.fixture().operatorId(), "TOUR_OPERATOR"), review.id(), VALID)).getStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(failure(() -> service.update(new Actor(UUID.randomUUID(), "ADMIN"), review.id(), VALID)).getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(failure(() -> service.update(user(leg.owner()), UUID.randomUUID(), VALID)).getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(failure(() -> service.update(user(leg.owner()), review.id(), new ReviewInput(0, null, BODY))).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void authorOrAdminDeletesAndRevokeTaskIsWrittenOnce() {
        Leg leg = finished();
        AuthorReview review = db.inTx(() -> service.create(user(leg.owner()), leg.legId(), VALID));
        assertThat(failure(() -> service.delete(user(UUID.randomUUID()), review.id())).getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(failure(() -> service.delete(new Actor(leg.fixture().operatorId(), "TOUR_OPERATOR"), review.id())).getStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);
        db.inTx(() -> { service.delete(new Actor(UUID.randomUUID(), "ADMIN"), review.id()); return null; });
        assertThat(tasks("REVOKE")).isEqualTo(1);
        assertThat(db.jdbc.queryForObject("SELECT user_id FROM review_reward_tasks WHERE kind = 'REVOKE'", UUID.class)).isEqualTo(leg.owner());
        assertThat(failure(() -> service.delete(user(leg.owner()), review.id())).getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(tasks("REVOKE")).isEqualTo(1);
        assertThat(service.forLeg(user(leg.owner()), leg.legId()).eligible()).isTrue();
        assertThat(db.inTx(() -> service.create(user(leg.owner()), leg.legId(), VALID)).id()).isNotEqualTo(review.id());
    }

    @Test
    void publicListHidesUnlistedToursAndExposesNoIdentifiers() throws Exception {
        Leg first = finished(), second = finished();
        UUID tourId = first.fixture().tourId();
        db.jdbc.update("UPDATE tour_departures SET tour_id = ? WHERE id = ?", tourId, second.fixture().departureId());
        db.inTx(() -> service.create(user(first.owner()), first.legId(), new ReviewInput(9, null, BODY)));
        clock.advance(Duration.ofMinutes(1));
        db.inTx(() -> service.create(user(second.owner()), second.legId(), new ReviewInput(8, null, BODY)));

        ReviewPage page = service.publicReviews(tourId, 0, 10);
        assertThat(page.count()).isEqualTo(2);
        assertThat(page.averageRating()).isEqualTo(8.5);
        assertThat(page.totalPages()).isEqualTo(1);
        assertThat(page.items().get(0).rating()).isEqualTo(8);
        assertThat(page.items()).allSatisfy(item -> assertThat(item.label()).isEqualTo("VERIFIED_TRAVELLER"));
        String json = db.json.writeValueAsString(page);
        for (String leaked : List.of("orderLegId", "userId", "author", "holdId", "tourId", "owner", first.owner().toString(), first.legId().toString())) {
            assertThat(json).doesNotContain(leaked);
        }
        assertThat(service.publicReviews(tourId, 1, 1).items()).hasSize(1);
        assertThat(service.publicReviews(tourId, 1, 1).totalPages()).isEqualTo(2);

        db.jdbc.update("UPDATE tours SET active = false WHERE id = ?", tourId);
        assertThat(failure(() -> service.publicReviews(tourId, 0, 10)).getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        db.jdbc.update("UPDATE tours SET active = true, status = 'PENDING_APPROVAL' WHERE id = ?", tourId);
        assertThat(failure(() -> service.publicReviews(tourId, 0, 10)).getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(failure(() -> service.publicReviews(UUID.randomUUID(), 0, 10)).getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void emptyListHasNullAverageAndHalfUpRounding() {
        Leg leg = finished();
        UUID tourId = leg.fixture().tourId();
        ReviewPage empty = service.publicReviews(tourId, 0, 10);
        assertThat(empty.count()).isZero();
        assertThat(empty.averageRating()).isNull();
        assertThat(empty.totalPages()).isZero();
        assertThat(failure(() -> service.publicReviews(tourId, -1, 10)).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(failure(() -> service.publicReviews(tourId, 0, 51)).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        int[] ratings = {1, 2, 2};
        for (int rating : ratings) {
            Leg other = finished();
            db.jdbc.update("UPDATE tour_departures SET tour_id = ? WHERE id = ?", tourId, other.fixture().departureId());
            db.inTx(() -> service.create(user(other.owner()), other.legId(), new ReviewInput(rating, null, BODY)));
        }
        assertThat(service.publicReviews(tourId, 0, 10).averageRating()).isEqualTo(1.7);
    }

    @Test
    void operatorPreviewIsOwnerOrAdminAndIgnoresApprovalState() {
        Leg leg = finished();
        UUID tourId = leg.fixture().tourId();
        db.inTx(() -> service.create(user(leg.owner()), leg.legId(), VALID));
        db.jdbc.update("UPDATE tours SET status = 'DRAFT', active = false WHERE id = ?", tourId);
        Actor operator = new Actor(leg.fixture().operatorId(), "TOUR_OPERATOR");
        assertThat(service.operatorReviews(operator, tourId, 0, 10).count()).isEqualTo(1);
        assertThat(service.operatorReviews(new Actor(UUID.randomUUID(), "ADMIN"), tourId, 0, 10).count()).isEqualTo(1);
        assertThat(failure(() -> service.operatorReviews(new Actor(UUID.randomUUID(), "TOUR_OPERATOR"), tourId, 0, 10)).getStatus())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(failure(() -> service.operatorReviews(operator, UUID.randomUUID(), 0, 10)).getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void rollbackRemovesReviewAndGrantTaskTogether() {
        Leg leg = finished();
        assertThatThrownBy(() -> db.inTx(() -> {
            service.create(user(leg.owner()), leg.legId(), VALID);
            throw new IllegalStateException("rollback");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM tour_reviews", Long.class)).isZero();
        assertThat(tasks("GRANT")).isZero();
    }
}
