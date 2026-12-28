package com.example.hotelservice.Hotel.controller;

import com.example.hotelservice.City.repository.CityRepository;
import com.example.hotelservice.City.service.LocationService;
import com.example.hotelservice.Hotel.dto.request.HotelOfferCriteria;
import com.example.hotelservice.Hotel.dto.response.HotelOfferResponse;
import com.example.hotelservice.Hotel.entity.Hotel;
import com.example.hotelservice.Hotel.enums.HotelApprovalStatus;
import com.example.hotelservice.Hotel.mapper.HotelMapper;
import com.example.hotelservice.Hotel.service.HotelService;
import com.example.hotelservice.Hotel.service.HotelOfferSearchService;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/hotels")
@RequiredArgsConstructor
public class HotelOfferController {
    private final HotelService hotels;
    private final HotelMapper mapper;
    private final HotelOfferSearchService offers;
    private final LocationService locations;
    private final CityRepository cities;
    private final com.example.hotelservice.Amenity.service.AmenityCatalogService amenities;
    private final com.example.hotelservice.Review.service.ReviewSummaryService summaries;
    private final com.example.hotelservice.Hotel.service.HotelOfferCandidates candidateReader;

    @ModelAttribute
    public void validateTypeCodes(jakarta.servlet.http.HttpServletRequest request) {
        String[] amenitiesRaw = request.getParameterValues("amenityCodes");
        if (amenitiesRaw != null) for (String code : amenitiesRaw) {
            if (!code.matches("[A-Z][A-Z0-9_]{0,63}")) throw new IllegalArgumentException("Mã tiện nghi không hợp lệ");
        }
        String[] raw = request.getParameterValues("accommodationTypes");
        if (raw != null) for (String code : raw) {
            if (code.isBlank()) throw new IllegalArgumentException("Loại hình lưu trú không hợp lệ");
            com.example.hotelservice.Hotel.enums.AccommodationType.parse(code);
        }
    }

    /** Offset pages are coherent within one snapshot, not pinned across separate requests. */
    @GetMapping("/offers/page")
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public com.example.hotelservice.Hotel.dto.response.HotelOfferPageResponse searchPage(
            @ModelAttribute HotelOfferCriteria criteria,
            @ModelAttribute com.example.hotelservice.Hotel.dto.request.HotelOfferPageCriteria page,
            jakarta.servlet.http.HttpServletRequest request) {
        return page(criteria.withoutText(),page,request,null);
    }

    /** Not mapped: {@link HotelTextSearchController} embeds the query first, so that no connection is held meanwhile. */
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public com.example.hotelservice.Hotel.dto.response.HotelOfferPageResponse searchPageByText(HotelOfferCriteria criteria,
            com.example.hotelservice.Hotel.dto.request.HotelOfferPageCriteria page,jakarta.servlet.http.HttpServletRequest request,
            java.util.function.Function<List<com.example.hotelservice.Hotel.dto.response.HotelOfferPageResponse.RatedOffer>,
                    com.example.hotelservice.search.HotelTextSearch.Ranking> ranker) {
        return page(criteria,page,request,ranker);
    }

    private com.example.hotelservice.Hotel.dto.response.HotelOfferPageResponse page(HotelOfferCriteria criteria,
            com.example.hotelservice.Hotel.dto.request.HotelOfferPageCriteria page,jakarta.servlet.http.HttpServletRequest request,
            java.util.function.Function<List<com.example.hotelservice.Hotel.dto.response.HotelOfferPageResponse.RatedOffer>,
                    com.example.hotelservice.search.HotelTextSearch.Ranking> ranker) {
        // A literal amenity may contain a comma; collection conversion must not split it.
        String[] literalAmenities=request.getParameterValues("amenities");
        page=new com.example.hotelservice.Hotel.dto.request.HotelOfferPageCriteria(page.page(),page.size(),page.sort(),
                page.starRatings(),page.guestRatings(),literalAmenities==null?null:Arrays.asList(literalAmenities));
        if(ranker==null)page.validate();else page.validateForText();
        var entities=candidateHotels(criteria);
        List<HotelOfferResponse> candidates=new ArrayList<>();
        var eligibility=candidateReader.read(new ArrayList<>(entities.values()));
        var inventory=offers.availabilityFor(eligibility,criteria);
        var approved=offers.approvalFor(eligibility,criteria);
        for(var facts:eligibility) {
            offers.match(facts,criteria,inventory,approved).ifPresent(offer->candidates.add(new HotelOfferResponse(facts,offer)));
        }
        var reviewIds=candidates.stream().map(c->c.hotel().id()).distinct().toList();
        Map<UUID,com.example.hotelservice.Review.dto.response.ReviewSummaryResponse> facts=new HashMap<>();
        for(int offset=0;offset<reviewIds.size();offset+=com.example.hotelservice.Review.service.ReviewSummaryService.MAX_HOTELS)
            for(var summary:summaries.summarize(reviewIds.subList(offset,Math.min(offset+com.example.hotelservice.Review.service.ReviewSummaryService.MAX_HOTELS,reviewIds.size()))))facts.put(summary.hotelId(),summary);
        var selection=com.example.hotelservice.Hotel.service.HotelOfferPaging.page(candidates,facts,page,ranker);
        // Full public representations only for the selected page, mapped with one batched fact read.
        var details=selection.content().isEmpty() ? List.<com.example.hotelservice.Hotel.dto.response.HotelResponse>of()
                : mapper.toPublicHotelResponses(selection.content().stream().map(selected->entities.get(selected.hotel().id())).toList());
        var content=java.util.stream.IntStream.range(0,selection.content().size()).mapToObj(i->{
                var selected=selection.content().get(i);
                return new com.example.hotelservice.Hotel.dto.response.HotelOfferPageResponse.RatedOffer(
                        details.get(i),selected.offer(),selected.reviews(),selected.match());}).toList();
        return new com.example.hotelservice.Hotel.dto.response.HotelOfferPageResponse(content,selection.page(),selection.size(),
                selection.totalElements(),selection.totalPages(),selection.sort(),selection.availableAmenities(),selection.search());
    }

    /** Additive contract; legacy hotel lists keep their response shape. */
    @GetMapping("/offers")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<HotelOfferResponse> search(@ModelAttribute HotelOfferCriteria requested) {
        var criteria = requested.withoutText();
        List<HotelOfferResponse> result = new ArrayList<>();
        var hotels = new ArrayList<>(candidateHotels(criteria).values());
        if (hotels.isEmpty()) return result;
        // One batched fact read for all candidates; approval/availability read once per request
        // within this REPEATABLE_READ transaction instead of once per hotel.
        var responses = mapper.toPublicHotelResponses(hotels);
        var inventory = offers.availabilityFor(responses,criteria);
        var approved = offers.approvalFor(responses,criteria);
        for (var response : responses)
            offers.match(response,criteria,inventory,approved).ifPresent(offer -> result.add(new HotelOfferResponse(response,offer)));
        return result;
    }

    private Map<UUID,Hotel> candidateHotels(HotelOfferCriteria criteria) {
        criteria.validate();
        amenities.validateCodes(criteria.amenityCodes());
        Set<UUID> cityIds = new HashSet<>();
        boolean locationFilter = criteria.hasLocation();
        if (criteria.cityId() != null) cityIds.add(criteria.cityId());
        else if (criteria.provinceId() != null) cities.findByProvince_Id(criteria.provinceId()).forEach(c -> cityIds.add(c.getId()));
        else if (locationFilter) {
            for (var location : locations.searchLocations(criteria.cityName())) {
                if ("CITY".equals(location.type())) cityIds.add(location.id());
                else if ("PROVINCE".equals(location.type())) cities.findByProvince_Id(location.id()).forEach(c -> cityIds.add(c.getId()));
            }
        }
        if (locationFilter && cityIds.isEmpty()) return Map.of();
        List<Hotel> candidates;
        if (criteria.hasHotelName()) candidates = hotels.searchByName(criteria.hotelName());
        else if (!locationFilter) candidates = hotels.getAllApprovedHotels();
        else candidates = hotels.getByCities(cityIds);
        Map<UUID,Hotel> unique = new TreeMap<>();
        for (var hotel : candidates) {
            if (Boolean.TRUE.equals(hotel.getIsActive()) && hotel.getApprovedStatus() == HotelApprovalStatus.APPROVED
                    && criteria.matchesType(hotel.getAccommodationType())
                    && (!locationFilter || cityIds.contains(hotel.getCityId()))) unique.put(hotel.getId(),hotel);
        }
        if(criteria.amenityCodes()!=null && !criteria.amenityCodes().isEmpty())
            unique.keySet().retainAll(amenities.matchingHotels(unique.keySet(),criteria.amenityCodes()));
        return unique;
    }
}
