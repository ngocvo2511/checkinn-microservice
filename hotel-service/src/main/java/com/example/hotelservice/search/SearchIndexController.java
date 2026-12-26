package com.example.hotelservice.search;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Administrators only, enforced in SecurityConfig. */
@RestController
@RequestMapping("/admin/search-index")
@RequiredArgsConstructor
@ConditionalOnProperty("hotel.text-search.enabled")
public class SearchIndexController {
    private final SearchIndexJob job;

    @GetMapping
    public SearchIndexJob.Status status() {
        return job.status();
    }

    @PostMapping("/rebuild")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public SearchIndexJob.Status rebuild() {
        job.requestRebuild();
        return job.status();
    }
}
