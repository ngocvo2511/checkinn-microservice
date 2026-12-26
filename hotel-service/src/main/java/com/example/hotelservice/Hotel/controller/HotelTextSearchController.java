package com.example.hotelservice.Hotel.controller;

import com.example.hotelservice.Hotel.dto.request.HotelOfferCriteria;
import com.example.hotelservice.Hotel.dto.request.HotelOfferPageCriteria;
import com.example.hotelservice.Hotel.dto.response.HotelOfferPageResponse;
import com.example.hotelservice.search.HotelTextSearch;
import com.example.hotelservice.search.SearchMode;
import com.example.hotelservice.search.TextSearchUnavailableException;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The offers search with a text query. Without {@code q} the request goes to {@link HotelOfferController}. */
@RestController
@RequestMapping("/hotels")
@RequiredArgsConstructor
public class HotelTextSearchController {
    private final HotelOfferController offers;
    private final ObjectProvider<HotelTextSearch> textSearch;

    @ModelAttribute
    public void validateCodes(HttpServletRequest request) {
        offers.validateTypeCodes(request);
    }

    @GetMapping(value = "/offers/page", params = "q")
    public HotelOfferPageResponse search(@ModelAttribute HotelOfferCriteria criteria, @ModelAttribute HotelOfferPageCriteria page,
            @RequestParam(defaultValue = "HYBRID") SearchMode mode, @RequestParam(defaultValue = "true") boolean rerank,
            HttpServletRequest request) {
        criteria.validate();
        page.validateForText();
        var search = textSearch.getIfAvailable();
        if (search == null) throw new TextSearchUnavailableException(TextSearchUnavailableException.Reason.SEARCH_NOT_READY);
        var prepared = search.prepare(criteria.textQuery(), mode, rerank);
        return offers.searchPageByText(criteria, page, request, hotels -> search.rank(prepared, hotels));
    }
}
