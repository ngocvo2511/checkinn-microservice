package com.example.hotelservice.Hotel.dto.response;

import com.example.hotelservice.Review.dto.response.ReviewSummaryResponse;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/** {@code search} and {@code match} exist only in answers to a text query. */
public record HotelOfferPageResponse(List<RatedOffer> content,int page,int size,long totalElements,
        int totalPages,String sort,List<String> availableAmenities,
        @JsonInclude(JsonInclude.Include.NON_NULL) TextSearchInfo search) {
    public record RatedOffer(HotelResponse hotel,HotelOfferResponse.RoomOffer offer,ReviewSummaryResponse reviews,
            @JsonInclude(JsonInclude.Include.NON_NULL) TextMatch match) {}
}
