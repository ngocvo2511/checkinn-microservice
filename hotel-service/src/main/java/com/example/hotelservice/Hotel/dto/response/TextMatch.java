package com.example.hotelservice.Hotel.dto.response;

import com.example.hotelservice.search.SourceType;
import java.util.List;

/** Position by fit with the text query. {@code sources} names content types only, never the content. */
public record TextMatch(int rank, double score, List<SourceType> sources) {}
