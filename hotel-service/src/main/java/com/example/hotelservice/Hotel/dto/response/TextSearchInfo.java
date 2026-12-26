package com.example.hotelservice.Hotel.dto.response;

import com.example.hotelservice.search.SearchMode;

/** {@code modelVersion} is null for keyword search, which uses no model. */
public record TextSearchInfo(SearchMode mode, boolean reranked, long indexRevision, String modelVersion) {}
