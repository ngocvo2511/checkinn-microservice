package com.example.hotelservice.search;

import com.example.hotelservice.search.PassageSearch.Passage;
import com.example.hotelservice.validation.InputValidation.InvalidInput;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Public reads: help articles, and passages of them or of one public hotel that may answer a question. */
@RestController
@RequiredArgsConstructor
public class PassageController {
    private static final int MIN_QUESTION = 2;
    private static final int MAX_QUESTION = 300;

    private final HelpArticles articles;
    private final PassageSearch search;

    public record Passages(List<Passage> passages) {}

    @GetMapping("/help-articles")
    public HelpArticles.Catalog articles() {
        return articles.catalog();
    }

    @GetMapping("/help-articles/passages")
    public Passages help(@RequestParam(required = false) String q) {
        return new Passages(search.help(question(q)));
    }

    @GetMapping("/hotels/{hotelId}/passages")
    public Passages hotel(@PathVariable UUID hotelId, @RequestParam(required = false) UUID roomTypeId, @RequestParam(required = false) String q) {
        return new Passages(search.hotel(hotelId, roomTypeId, question(q)));
    }

    private static String question(String q) {
        String question = q == null ? "" : q.strip();
        if (question.length() < MIN_QUESTION || question.length() > MAX_QUESTION)
            throw new InvalidInput(Map.of("q", "must have between " + MIN_QUESTION + " and " + MAX_QUESTION + " characters"));
        return question;
    }
}
