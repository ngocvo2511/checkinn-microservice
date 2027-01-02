package com.example.hotelservice.Review.service;

import com.example.hotelservice.Hotel.entity.Hotel;
import com.example.hotelservice.Hotel.repository.HotelRepository;
import com.example.hotelservice.Hotel.service.UserGrpcClient;
import com.example.hotelservice.Review.dto.request.CreateReviewRequest;
import com.example.hotelservice.Review.entity.HotelReview;
import com.example.hotelservice.Review.mapper.ReviewMapper;
import com.example.hotelservice.Review.repository.HotelReviewRepository;
import com.example.hotelservice.Review.repository.ReviewFeedbackRepository;
import com.example.hotelservice.Review.repository.ReviewResponseRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReviewServiceTest {

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = com.example.hotelservice.Review.enums.ReviewStatus.class, names = {"PENDING", "REJECTED"})
    void publicDetailNeverReturnsUnpublishedReview(com.example.hotelservice.Review.enums.ReviewStatus status) {
        UUID id = UUID.randomUUID();
        when(hotelReviewRepository.findById(id)).thenReturn(Optional.of(HotelReview.builder().id(id).status(status).build()));
        assertThatThrownBy(() -> reviewService.getReviewById(id, UUID.randomUUID())).isInstanceOf(jakarta.persistence.EntityNotFoundException.class);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = com.example.hotelservice.Review.enums.ReviewStatus.class, names = {"PENDING", "REJECTED"})
    void publicResponseDoesNotRevealUnpublishedParent(com.example.hotelservice.Review.enums.ReviewStatus status) {
        UUID id = UUID.randomUUID();
        when(hotelReviewRepository.findById(id)).thenReturn(Optional.of(HotelReview.builder().id(id).status(status).build()));
        assertThatThrownBy(() -> reviewService.getReviewResponse(id)).isInstanceOf(jakarta.persistence.EntityNotFoundException.class);
        org.mockito.Mockito.verifyNoInteractions(reviewResponseRepository);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = com.example.hotelservice.Review.enums.ReviewStatus.class, names = {"PENDING", "REJECTED"})
    void unpublishedReviewsCannotReceivePublicVotes(com.example.hotelservice.Review.enums.ReviewStatus status) {
        UUID id = UUID.randomUUID();
        when(hotelReviewRepository.findByIdForUpdate(id)).thenReturn(Optional.of(HotelReview.builder().id(id).status(status).build()));
        assertThatThrownBy(() -> reviewService.markReviewHelpful(id, UUID.randomUUID())).isInstanceOf(jakarta.persistence.EntityNotFoundException.class);
        verify(hotelReviewRepository, never()).save(any());
    }

    @Test void privateBookingLookupUsesOnlyTheAuthenticatedGuestsTupleAndIncludesUnpublished() {
        UUID booking = UUID.randomUUID(), author = UUID.randomUUID();
        when(hotelReviewRepository.findByBookingIdAndGuestId(booking, author)).thenReturn(Optional.of(
                HotelReview.builder().id(UUID.randomUUID()).bookingId(booking).guestId(author)
                        .status(com.example.hotelservice.Review.enums.ReviewStatus.REJECTED).build()));
        assertThat(reviewService.getReviewByBookingId(booking, author)).isPresent();
        verify(hotelReviewRepository, never()).findAll();
    }

    @Test void concurrentDuplicateConstraintHasTheSameControlledErrorAsSequentialDuplicate() {
        var duplicate = new org.springframework.dao.DataIntegrityViolationException("private database details",
                new java.sql.SQLException("private constraint details", "23505"));
        when(hotelReviewRepository.save(any())).thenThrow(duplicate);
        when(hotelReviewRepository.saveAndFlush(any())).thenThrow(duplicate);
        var request = CreateReviewRequest.builder().hotelId(UUID.randomUUID()).bookingId(UUID.randomUUID()).rating(BigDecimal.TEN).build();
        assertThatThrownBy(() -> reviewService.createReview(request, UUID.randomUUID()))
                .isInstanceOf(IllegalStateException.class).hasMessageNotContaining("private");
    }

    @Test void storageFailuresCannotExposeSqlDetails() {
        when(hotelReviewRepository.saveAndFlush(any())).thenThrow(new org.springframework.dao.DataIntegrityViolationException(
                "private SQL statement", new java.sql.SQLException("private column values", "23514")));
        var request = CreateReviewRequest.builder().hotelId(UUID.randomUUID()).bookingId(UUID.randomUUID()).rating(BigDecimal.TEN).build();
        assertThatThrownBy(() -> reviewService.createReview(request, UUID.randomUUID()))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class, error -> {
                    assertThat(error.getStatusCode().value()).isEqualTo(503);
                    assertThat(error.getReason()).doesNotContain("private");
                });
    }

    @Test void authorCanEditOwnUnpublishedReviewWithoutPublishingIt() {
        UUID id = UUID.randomUUID(), author = UUID.randomUUID();
        var review = HotelReview.builder().id(id).guestId(author)
                .status(com.example.hotelservice.Review.enums.ReviewStatus.REJECTED).build();
        when(hotelReviewRepository.findByIdForUpdate(id)).thenReturn(Optional.of(review));
        when(hotelReviewRepository.save(any())).thenAnswer(call -> call.getArgument(0));
        var update = new com.example.hotelservice.Review.dto.request.UpdateReviewRequest(); update.setTitle("Updated private title");
        assertThat(reviewService.updateReview(id, update, author).getStatus()).isEqualTo(com.example.hotelservice.Review.enums.ReviewStatus.REJECTED);
    }

    private HotelReviewRepository hotelReviewRepository;
    private HotelRepository hotelRepository;
    private ReviewResponseRepository reviewResponseRepository;
    private ReviewService reviewService;
    private ReviewEligibilityClient eligibility;
    private com.example.hotelservice.Review.reward.ReviewRewardTaskRepository rewardTasks;

    private com.example.hotelservice.Review.reward.ReviewRewardTask savedTask() {
        var captor = org.mockito.ArgumentCaptor.forClass(com.example.hotelservice.Review.reward.ReviewRewardTask.class);
        verify(rewardTasks).save(captor.capture());
        return captor.getValue();
    }

    @Test
    void createReviewQueuesOneGrantTaskFromTheReviewRowAndSignedGuest() {
        UUID hotel = UUID.randomUUID(), guest = UUID.randomUUID(), booking = UUID.randomUUID(), reviewId = UUID.randomUUID();
        when(hotelReviewRepository.saveAndFlush(any())).thenAnswer(call -> {
            HotelReview review = call.getArgument(0);
            review.setId(reviewId);
            return review;
        });
        reviewService.createReview(CreateReviewRequest.builder().hotelId(hotel).bookingId(booking)
                .rating(BigDecimal.TEN).build(), guest);
        var task = savedTask();
        assertThat(task.getKind()).isEqualTo(com.example.hotelservice.Review.reward.ReviewRewardKind.GRANT);
        assertThat(task.getStatus()).isEqualTo(com.example.hotelservice.Review.reward.ReviewRewardStatus.PENDING);
        assertThat(task.getReviewId()).isEqualTo(reviewId);
        assertThat(task.getBookingId()).isEqualTo(booking);
        assertThat(task.getGuestId()).isEqualTo(guest);
    }

    @Test
    void duplicateReviewLeavesNoTask() {
        UUID hotel = UUID.randomUUID(), guest = UUID.randomUUID(), booking = UUID.randomUUID();
        when(hotelReviewRepository.findByHotelIdAndGuestIdAndBookingId(hotel, guest, booking))
                .thenReturn(Optional.of(HotelReview.builder().id(UUID.randomUUID()).build()));
        assertThatThrownBy(() -> reviewService.createReview(CreateReviewRequest.builder().hotelId(hotel)
                .bookingId(booking).rating(BigDecimal.TEN).build(), guest)).isInstanceOf(ReviewConflictException.class);
        org.mockito.Mockito.verifyNoInteractions(rewardTasks);
    }

    @Test
    void racingDuplicateInsertLeavesNoTask() {
        when(hotelReviewRepository.saveAndFlush(any())).thenThrow(new org.springframework.dao.DataIntegrityViolationException(
                "x", new java.sql.SQLException("x", "23505")));
        assertThatThrownBy(() -> reviewService.createReview(CreateReviewRequest.builder().hotelId(UUID.randomUUID())
                .bookingId(UUID.randomUUID()).rating(BigDecimal.TEN).build(), UUID.randomUUID()))
                .isInstanceOf(ReviewConflictException.class);
        org.mockito.Mockito.verifyNoInteractions(rewardTasks);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void authorAndAdminDeleteQueueARevokeTaskForTheAuthor(boolean admin) {
        UUID reviewId = UUID.randomUUID(), author = UUID.randomUUID(), booking = UUID.randomUUID(), caller = admin ? UUID.randomUUID() : author;
        when(hotelReviewRepository.findByIdForUpdate(reviewId)).thenReturn(Optional.of(
                HotelReview.builder().id(reviewId).guestId(author).bookingId(booking).build()));
        reviewService.deleteReview(reviewId, caller, admin);
        verify(hotelReviewRepository).deleteById(reviewId);
        var task = savedTask();
        assertThat(task.getKind()).isEqualTo(com.example.hotelservice.Review.reward.ReviewRewardKind.REVOKE);
        assertThat(task.getReviewId()).isEqualTo(reviewId);
        assertThat(task.getBookingId()).isEqualTo(booking);
        assertThat(task.getGuestId()).isEqualTo(author);
    }

    @Test
    void unauthorizedDeleteQueuesNothing() {
        UUID reviewId = UUID.randomUUID();
        when(hotelReviewRepository.findByIdForUpdate(reviewId)).thenReturn(Optional.of(
                HotelReview.builder().id(reviewId).guestId(UUID.randomUUID()).bookingId(UUID.randomUUID()).build()));
        assertThatThrownBy(() -> reviewService.deleteReview(reviewId, UUID.randomUUID(), false)).isInstanceOf(SecurityException.class);
        org.mockito.Mockito.verifyNoInteractions(rewardTasks);
    }

    @Test
    void editingAReviewQueuesNothing() {
        UUID reviewId = UUID.randomUUID(), author = UUID.randomUUID();
        var review = HotelReview.builder().id(reviewId).guestId(author).bookingId(UUID.randomUUID())
                .rating(BigDecimal.ONE).status(com.example.hotelservice.Review.enums.ReviewStatus.PUBLISHED).build();
        when(hotelReviewRepository.findByIdForUpdate(reviewId)).thenReturn(Optional.of(review));
        when(hotelReviewRepository.save(any())).thenReturn(review);
        reviewService.updateReview(reviewId, com.example.hotelservice.Review.dto.request.UpdateReviewRequest.builder()
                .title("Edited").build(), author);
        org.mockito.Mockito.verifyNoInteractions(rewardTasks);
    }

    private ReviewFeedbackRepository reviewFeedbackRepository;
    private final UserGrpcClient users = mock(UserGrpcClient.class);

    @Test
    void reviewPageReadsTheCallersFeedbackOnceAndSurvivesAMissingUserService() {
        UUID hotel = UUID.randomUUID(), caller = UUID.randomUUID(), known = UUID.randomUUID(), unreachable = UUID.randomUUID();
        var published = com.example.hotelservice.Review.enums.ReviewStatus.PUBLISHED;
        var first = HotelReview.builder().id(UUID.randomUUID()).hotelId(hotel).guestId(known).status(published).build();
        var second = HotelReview.builder().id(UUID.randomUUID()).hotelId(hotel).guestId(unreachable).status(published).build();
        var page = PageRequest.of(0, 10);
        when(hotelReviewRepository.findByHotelIdAndStatusOrderByCreatedAtDesc(hotel, published, page)).thenReturn(new PageImpl<>(List.of(first, second), page, 2));
        when(users.findDisplayName(known)).thenReturn("Synthetic Guest");
        when(users.findDisplayName(unreachable)).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE));
        when(reviewFeedbackRepository.findByUserIdAndReviewIdIn(caller, List.of(first.getId(), second.getId()))).thenReturn(List.of(
                com.example.hotelservice.Review.entity.ReviewFeedback.builder().reviewId(second.getId()).userId(caller)
                        .feedbackType(com.example.hotelservice.Review.enums.FeedbackType.HELPFUL).build()));

        var rows = reviewService.getHotelReviews(hotel, page, caller).getContent();
        assertThat(rows.get(0).getGuestName()).isEqualTo("Synthetic Guest");
        assertThat(rows.get(0).getUserFeedback()).isNull();
        assertThat(rows.get(1).getUserFeedback()).isEqualTo("HELPFUL");
        verify(reviewFeedbackRepository, never()).findByReviewIdAndUserId(any(), any());

        reviewService.getHotelReviews(hotel, page);
        verify(reviewFeedbackRepository, org.mockito.Mockito.times(1)).findByUserIdAndReviewIdIn(any(), any());
    }

    @BeforeEach
    void setUp() {
        hotelReviewRepository = mock(HotelReviewRepository.class);
        reviewResponseRepository = mock(ReviewResponseRepository.class);
        reviewFeedbackRepository = mock(ReviewFeedbackRepository.class);
        hotelRepository = mock(HotelRepository.class);
        when(hotelRepository.findById(any())).thenReturn(Optional.of(com.example.hotelservice.Hotel.entity.Hotel.builder()
                .isActive(true).approvedStatus(com.example.hotelservice.Hotel.enums.HotelApprovalStatus.APPROVED).build()));
        rewardTasks = mock(com.example.hotelservice.Review.reward.ReviewRewardTaskRepository.class);
        eligibility = mock(ReviewEligibilityClient.class);
        when(eligibility.isEligible(any(), any(), any())).thenReturn(true);
        reviewService = new ReviewService(
                hotelReviewRepository,
                reviewResponseRepository,
                reviewFeedbackRepository,
                new ReviewMapper(),
                users,
                hotelRepository,
                eligibility,
                rewardTasks
        );
    }

    @Test
    void missingBookingCannotCreateReview() {
        var request = CreateReviewRequest.builder().hotelId(UUID.randomUUID()).build();
        assertThatThrownBy(() -> reviewService.createReview(request, UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
        verify(hotelReviewRepository, never()).save(any());
        org.mockito.Mockito.verifyNoInteractions(eligibility);
    }

    @Test
    void ineligibleBookingCannotCreateReview() {
        UUID booking = UUID.randomUUID(), guest = UUID.randomUUID(), hotel = UUID.randomUUID();
        when(eligibility.isEligible(booking, guest, hotel)).thenReturn(false);
        var request = CreateReviewRequest.builder().bookingId(booking).hotelId(hotel).build();
        assertThatThrownBy(() -> reviewService.createReview(request, guest)).isInstanceOf(SecurityException.class);
        verify(hotelReviewRepository, never()).save(any());
    }

    @Test
    void bookingOutageCannotCreateReview() {
        when(eligibility.isEligible(any(), any(), any())).thenThrow(
                new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE));
        var request = CreateReviewRequest.builder().bookingId(UUID.randomUUID()).hotelId(UUID.randomUUID()).build();
        assertThatThrownBy(() -> reviewService.createReview(request, UUID.randomUUID()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        verify(hotelReviewRepository, never()).save(any());
    }

    @Test
    void createReviewRejectsDuplicateReviewForSameBooking() {
        UUID hotelId = UUID.randomUUID();
        UUID guestId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        CreateReviewRequest request = CreateReviewRequest.builder()
                .hotelId(hotelId)
                .bookingId(bookingId)
                .rating(BigDecimal.TEN)
                .title("Great")
                .content("Great hotel stay")
                .build();

        when(hotelReviewRepository.findByHotelIdAndGuestIdAndBookingId(hotelId, guestId, bookingId))
                .thenReturn(Optional.of(HotelReview.builder().id(UUID.randomUUID()).build()));

        assertThatThrownBy(() -> reviewService.createReview(request, guestId))
                .isInstanceOf(IllegalStateException.class);

        verify(hotelReviewRepository, never()).save(any());
    }

    @Test
    void createReviewPersistsPublishedReviewForFirstReview() {
        UUID hotelId = UUID.randomUUID();
        UUID guestId = UUID.randomUUID();
        UUID bookingId = UUID.randomUUID();
        CreateReviewRequest request = CreateReviewRequest.builder()
                .hotelId(hotelId)
                .bookingId(bookingId)
                .rating(BigDecimal.valueOf(9))
                .title("Great")
                .content("Great hotel stay")
                .build();

        when(hotelReviewRepository.findByHotelIdAndGuestIdAndBookingId(hotelId, guestId, bookingId))
                .thenReturn(Optional.empty());
        when(hotelReviewRepository.saveAndFlush(any(HotelReview.class))).thenAnswer(invocation -> {
            HotelReview review = invocation.getArgument(0);
            review.setId(UUID.randomUUID());
            return review;
        });

        var response = reviewService.createReview(request, guestId);

        assertThat(response.getGuestId()).isEqualTo(guestId);
        assertThat(response.getStatus().name()).isEqualTo("PUBLISHED");
        verify(hotelReviewRepository).saveAndFlush(any(HotelReview.class));
    }

    @Test
    void getReviewsByOwnerAndHotelRejectsHotelOutsideOwnerScope() {
        UUID ownerId = UUID.randomUUID();
        UUID hotelId = UUID.randomUUID();

        when(hotelRepository.existsByIdAndOwnerId(hotelId, ownerId)).thenReturn(false);

        assertThatThrownBy(() -> reviewService.getReviewsByOwnerAndHotel(ownerId, hotelId, PageRequest.of(0, 10)))
                .isInstanceOf(SecurityException.class);

        verify(hotelReviewRepository, never()).findByHotelIdAndStatusOrderByCreatedAtDesc(any(), any(), any());
    }

    @Test
    void getReviewsByOwnerReturnsEmptyPageWhenOwnerHasNoHotels() {
        UUID ownerId = UUID.randomUUID();
        when(hotelRepository.findByOwnerId(ownerId)).thenReturn(List.of());

        var page = reviewService.getReviewsByOwner(ownerId, PageRequest.of(0, 10));

        assertThat(page.getContent()).isEmpty();
        verify(hotelReviewRepository, never()).findByHotelIdInAndStatusOrderByCreatedAtDesc(any(), any(), any());
    }

    @Test
    void getReviewsByOwnerReturnsPublishedReviewsForOwnedHotels() {
        UUID ownerId = UUID.randomUUID();
        UUID hotelId = UUID.randomUUID();
        UUID reviewId = UUID.randomUUID();
        Hotel hotel = Hotel.builder().id(hotelId).ownerId(ownerId).name("RTM Hotel").build();
        HotelReview review = HotelReview.builder()
                .id(reviewId)
                .hotelId(hotelId)
                .guestId(UUID.randomUUID())
                .rating(BigDecimal.valueOf(8))
                .title("Nice")
                .content("Nice stay")
                .build();

        when(hotelRepository.findByOwnerId(ownerId)).thenReturn(List.of(hotel));
        when(hotelReviewRepository.findByHotelIdInAndStatusOrderByCreatedAtDesc(any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(review)));
        when(hotelRepository.findById(hotelId)).thenReturn(Optional.of(hotel));

        var page = reviewService.getReviewsByOwner(ownerId, PageRequest.of(0, 10));

        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getContent().get(0).getHotelName()).isEqualTo("RTM Hotel");
    }
    @Test
    void anotherHotelOwnerCannotAddResponse() {
        UUID reviewId = UUID.randomUUID(), hotelId = UUID.randomUUID(), intruder = UUID.randomUUID();
        when(hotelReviewRepository.findByIdForUpdate(reviewId)).thenReturn(Optional.of(
                HotelReview.builder().id(reviewId).hotelId(hotelId).build()));
        var request = new com.example.hotelservice.Review.dto.request.CreateReviewResponseRequest();
        request.setContent("Thank you for your stay");
        assertThatThrownBy(() -> reviewService.addReviewResponse(reviewId, request, intruder))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void anotherGuestCannotDeleteReview() {
        UUID reviewId = UUID.randomUUID();
        when(hotelReviewRepository.findByIdForUpdate(reviewId)).thenReturn(Optional.of(
                HotelReview.builder().id(reviewId).guestId(UUID.randomUUID()).build()));
        assertThatThrownBy(() -> reviewService.deleteReview(reviewId, UUID.randomUUID(), false))
                .isInstanceOf(SecurityException.class);
        verify(hotelReviewRepository, never()).deleteById(any());
    }
    @Test
    void actualHotelOwnerCanAddResponse() {
        UUID reviewId = UUID.randomUUID(), hotelId = UUID.randomUUID(), owner = UUID.randomUUID();
        when(hotelReviewRepository.findByIdForUpdate(reviewId)).thenReturn(Optional.of(
                HotelReview.builder().id(reviewId).hotelId(hotelId).build()));
        when(hotelRepository.existsByIdAndOwnerId(hotelId, owner)).thenReturn(true);
        var repository = reviewResponseRepository;
        when(repository.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));
        var request = new com.example.hotelservice.Review.dto.request.CreateReviewResponseRequest();
        request.setContent("Thank you for your stay");
        var result = reviewService.addReviewResponse(reviewId, request, owner);
        assertThat(result.getOwnerId()).isEqualTo(owner);
        verify(repository).saveAndFlush(any());
    }

    @Test
    void reviewAuthorAndAdministratorCanDelete() {
        UUID reviewId = UUID.randomUUID(), author = UUID.randomUUID();
        when(hotelReviewRepository.findByIdForUpdate(reviewId)).thenReturn(Optional.of(
                HotelReview.builder().id(reviewId).guestId(author).build()));
        reviewService.deleteReview(reviewId, author, false);
        reviewService.deleteReview(reviewId, UUID.randomUUID(), true);
        org.mockito.Mockito.verify(hotelReviewRepository, org.mockito.Mockito.times(2)).deleteById(reviewId);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void legacyUnrelatedResponseAuthorCannotModifyResponse(boolean delete) {
        UUID responseId = UUID.randomUUID(), reviewId = UUID.randomUUID(), hotelId = UUID.randomUUID(), actor = UUID.randomUUID();
        when(reviewResponseRepository.findReviewIdById(responseId)).thenReturn(Optional.of(reviewId));
        when(reviewResponseRepository.findById(responseId)).thenReturn(Optional.of(
                com.example.hotelservice.Review.entity.ReviewResponse.builder()
                        .id(responseId).reviewId(reviewId).ownerId(actor).build()));
        when(hotelReviewRepository.findByIdForUpdate(reviewId)).thenReturn(Optional.of(
                HotelReview.builder().id(reviewId).hotelId(hotelId).build()));
        var request = new com.example.hotelservice.Review.dto.request.CreateReviewResponseRequest();
        request.setContent("Synthetic updated response");
        assertThatThrownBy(() -> {
            if (delete) reviewService.deleteReviewResponse(responseId, actor);
            else reviewService.updateReviewResponse(responseId, request, actor);
        }).isInstanceOf(SecurityException.class);
        verify(reviewResponseRepository, never()).save(any());
        verify(reviewResponseRepository, never()).deleteById(any());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void currentHotelOwnerCanModifyOwnResponse(boolean delete) {
        UUID responseId = UUID.randomUUID(), reviewId = UUID.randomUUID(), hotelId = UUID.randomUUID(), actor = UUID.randomUUID();
        when(reviewResponseRepository.findReviewIdById(responseId)).thenReturn(Optional.of(reviewId));
        when(reviewResponseRepository.findById(responseId)).thenReturn(Optional.of(
                com.example.hotelservice.Review.entity.ReviewResponse.builder()
                        .id(responseId).reviewId(reviewId).ownerId(actor).build()));
        when(hotelReviewRepository.findByIdForUpdate(reviewId)).thenReturn(Optional.of(
                HotelReview.builder().id(reviewId).hotelId(hotelId).build()));
        when(hotelRepository.existsByIdAndOwnerId(hotelId, actor)).thenReturn(true);
        when(reviewResponseRepository.save(any())).thenAnswer(call -> call.getArgument(0));
        if (delete) {
            reviewService.deleteReviewResponse(responseId, actor);
            verify(reviewResponseRepository).deleteById(responseId);
        } else {
            var request = new com.example.hotelservice.Review.dto.request.CreateReviewResponseRequest();
            request.setContent("Synthetic updated response");
            assertThat(reviewService.updateReviewResponse(responseId, request, actor).getContent())
                    .isEqualTo(request.getContent());
        }
    }
    @Test void hiddenHotelReviewsCannotBeReadOrVotedButOwnLookupRemainsAvailable() {
        UUID hotel = UUID.randomUUID(), review = UUID.randomUUID(), guest = UUID.randomUUID(), booking = UUID.randomUUID();
        var row = HotelReview.builder().id(review).hotelId(hotel).guestId(guest).bookingId(booking)
                .status(com.example.hotelservice.Review.enums.ReviewStatus.PUBLISHED).build();
        when(hotelRepository.findById(hotel)).thenReturn(Optional.of(com.example.hotelservice.Hotel.entity.Hotel.builder().isActive(false).build()));
        when(hotelReviewRepository.findById(review)).thenReturn(Optional.of(row));
        when(hotelReviewRepository.findByIdForUpdate(review)).thenReturn(Optional.of(row));
        when(hotelReviewRepository.findByBookingIdAndGuestId(booking, guest)).thenReturn(Optional.of(row));
        assertThatThrownBy(() -> reviewService.getReviewById(review)).isInstanceOf(jakarta.persistence.EntityNotFoundException.class);
        assertThatThrownBy(() -> reviewService.getHotelReviews(hotel, org.springframework.data.domain.PageRequest.of(0,10))).isInstanceOf(jakarta.persistence.EntityNotFoundException.class);
        assertThatThrownBy(() -> reviewService.getHotelReviewStats(hotel)).isInstanceOf(jakarta.persistence.EntityNotFoundException.class);
        assertThatThrownBy(() -> reviewService.getReviewResponse(review)).isInstanceOf(jakarta.persistence.EntityNotFoundException.class);
        assertThatThrownBy(() -> reviewService.markReviewHelpful(review, guest)).isInstanceOf(jakarta.persistence.EntityNotFoundException.class);
        assertThat(reviewService.getReviewByBookingId(booking,guest)).isPresent();
    }

}
