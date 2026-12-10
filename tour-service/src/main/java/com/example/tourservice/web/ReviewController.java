package com.example.tourservice.web;

import com.example.tourservice.review.ReviewService;
import com.example.tourservice.security.Actor;
import com.example.tourservice.web.dto.ReviewDtos.AuthorReview;
import com.example.tourservice.web.dto.ReviewDtos.LegReviewState;
import com.example.tourservice.web.dto.ReviewDtos.ReviewInput;
import com.example.tourservice.web.dto.ReviewDtos.ReviewPage;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** The author is always the token subject; a user id in the body or path is never read. */
@RestController
@RequestMapping("/api/tours")
@RequiredArgsConstructor
public class ReviewController {

    private final ReviewService reviews;

    @PostMapping("/legs/{orderLegId}/review")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthorReview create(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID orderLegId, @RequestBody ReviewInput input) {
        return reviews.create(Actor.require(jwt), orderLegId, input);
    }

    @GetMapping("/legs/{orderLegId}/review")
    public LegReviewState forLeg(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID orderLegId) {
        return reviews.forLeg(Actor.require(jwt), orderLegId);
    }

    @PutMapping("/reviews/{reviewId}")
    public AuthorReview update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reviewId, @RequestBody ReviewInput input) {
        return reviews.update(Actor.require(jwt), reviewId, input);
    }

    @DeleteMapping("/reviews/{reviewId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID reviewId) {
        reviews.delete(Actor.require(jwt), reviewId);
    }

    @GetMapping("/{tourId}/reviews")
    public ReviewPage publicReviews(@PathVariable UUID tourId, @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "10") int size) {
        return reviews.publicReviews(tourId, page, size);
    }

    @GetMapping("/operator/tours/{tourId}/reviews")
    public ReviewPage operatorReviews(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID tourId,
                                      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "10") int size) {
        return reviews.operatorReviews(Actor.requireOperator(jwt), tourId, page, size);
    }
}
