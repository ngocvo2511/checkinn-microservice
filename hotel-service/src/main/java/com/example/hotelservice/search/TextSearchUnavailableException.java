package com.example.hotelservice.search;

import lombok.Getter;

/** Text search cannot answer now; searches without a text query are unaffected. */
@Getter
public class TextSearchUnavailableException extends RuntimeException {
    public enum Reason { SEARCH_NOT_READY, SEARCH_BUSY }

    private final Reason reason;

    public TextSearchUnavailableException(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }
}
