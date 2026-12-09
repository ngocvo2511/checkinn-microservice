package com.example.transportservice.web;

import com.example.transportservice.security.Actor;
import com.example.transportservice.service.ReviewService;
import com.example.transportservice.web.dto.ReviewDtos.AuthorReview;
import com.example.transportservice.web.dto.ReviewDtos.LegReviewStatus;
import com.example.transportservice.web.dto.ReviewDtos.ReviewInput;
import com.example.transportservice.web.dto.ReviewDtos.ReviewPage;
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

/** The author comes from the token subject only; public payloads carry no user, order, leg or seat identifiers. */
@RestController
@RequestMapping("/api/transport")
@RequiredArgsConstructor
public class ReviewController {

    private final ReviewService reviews;

    @PostMapping("/legs/{orderLegId}/review")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthorReview create(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID orderLegId, @RequestBody ReviewInput input) {
        return reviews.create(Actor.require(jwt), orderLegId, input);
    }

    @GetMapping("/legs/{orderLegId}/review")
    public LegReviewStatus legStatus(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID orderLegId) {
        return reviews.legStatus(Actor.require(jwt), orderLegId);
    }

    @PutMapping("/reviews/{id}")
    public AuthorReview update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody ReviewInput input) {
        return reviews.update(Actor.require(jwt), id, input);
    }

    @DeleteMapping("/reviews/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        reviews.delete(Actor.require(jwt), id);
    }

    @GetMapping("/routes/{routeId}/reviews")
    public ReviewPage publicReviews(@PathVariable UUID routeId, @RequestParam(defaultValue = "0") int page,
                                    @RequestParam(defaultValue = "10") int size) {
        return reviews.publicReviews(routeId, page, size);
    }

    @GetMapping("/operator/routes/{routeId}/reviews")
    public ReviewPage operatorReviews(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID routeId,
                                      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "10") int size) {
        return reviews.operatorReviews(Actor.requireOperator(jwt), routeId, page, size);
    }
}
