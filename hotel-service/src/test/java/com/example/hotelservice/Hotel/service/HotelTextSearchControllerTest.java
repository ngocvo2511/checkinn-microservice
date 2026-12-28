package com.example.hotelservice.Hotel.service;

import com.example.hotelservice.Amenity.repository.HotelAmenityRepository;
import com.example.hotelservice.Amenity.service.AmenityCatalogService;
import com.example.hotelservice.City.repository.CityRepository;
import com.example.hotelservice.City.service.LocationService;
import com.example.hotelservice.Hotel.controller.HotelOfferController;
import com.example.hotelservice.Hotel.controller.HotelTextSearchController;
import com.example.hotelservice.Hotel.dto.response.HotelOfferPageResponse.RatedOffer;
import com.example.hotelservice.Hotel.dto.response.HotelOfferResponse.RoomOffer;
import com.example.hotelservice.Hotel.dto.response.HotelResponse;
import com.example.hotelservice.Hotel.dto.response.TextMatch;
import com.example.hotelservice.Hotel.dto.response.TextSearchInfo;
import com.example.hotelservice.Hotel.entity.Hotel;
import com.example.hotelservice.Hotel.enums.HotelApprovalStatus;
import com.example.hotelservice.Hotel.mapper.HotelMapper;
import com.example.hotelservice.Review.dto.response.ReviewSummaryResponse;
import com.example.hotelservice.Review.service.ReviewSummaryService;
import com.example.hotelservice.Room.repository.RoomTypeRepository;
import com.example.hotelservice.exception.GlobalExceptionHandler;
import com.example.hotelservice.search.HotelTextSearch;
import com.example.hotelservice.search.SearchMode;
import com.example.hotelservice.search.SourceType;
import com.example.hotelservice.search.TextSearchUnavailableException;
import com.example.hotelservice.search.TextSearchUnavailableException.Reason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HotelTextSearchControllerTest {
    private static final String PAGE = "/hotels/offers/page";
    private final HotelService hotels = mock(HotelService.class);
    private final HotelMapper mapper = mock(HotelMapper.class);
    private final HotelOfferSearchService offers = mock(HotelOfferSearchService.class);
    private final AmenityCatalogService amenities = mock(AmenityCatalogService.class);
    private final ReviewSummaryService summaries = mock(ReviewSummaryService.class);
    private final HotelTextSearch textSearch = mock(HotelTextSearch.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<HotelTextSearch> provider = mock(ObjectProvider.class);
    private final List<Hotel> entities = new ArrayList<>();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var controller = new HotelOfferController(hotels, mapper, offers, mock(LocationService.class), mock(CityRepository.class), amenities,
                summaries, new HotelOfferCandidates(mock(RoomTypeRepository.class), mock(HotelAmenityRepository.class), mapper));
        mvc = MockMvcBuilders.standaloneSetup(controller, new HotelTextSearchController(controller, provider))
                .setControllerAdvice(new GlobalExceptionHandler(), new com.example.hotelservice.api.ApiErrorBodyAdvice()).build();
        when(provider.getIfAvailable()).thenReturn(textSearch);
        when(textSearch.prepare(anyString(), any(), anyBoolean())).thenAnswer(call ->
                new HotelTextSearch.Prepared(call.getArgument(0), call.getArgument(1), call.getArgument(2), "m1", List.of(), 0));
        // Ranks in reverse order of the prices below.
        when(textSearch.rank(any(), anyList())).thenAnswer(call -> {
            List<RatedOffer> eligible = new ArrayList<>(call.<List<RatedOffer>>getArgument(1));
            eligible.sort(java.util.Comparator.comparing((RatedOffer r) -> r.offer().unitPrice()).reversed());
            Map<UUID, TextMatch> matches = new HashMap<>();
            for (var hotel : eligible) matches.put(hotel.hotel().id(), new TextMatch(matches.size() + 1, 0.5, List.of(SourceType.ROOM)));
            HotelTextSearch.Prepared prepared = call.getArgument(0);
            return new HotelTextSearch.Ranking(matches, new TextSearchInfo(prepared.mode(), prepared.rerank(), 7, "m1"));
        });
        for (int i = 0; i < 3; i++) addHotel(100 + i, i);
        when(hotels.getAllApprovedHotels()).thenReturn(entities);
        when(hotels.searchByName("Fixture")).thenReturn(entities);
        when(summaries.summarize(anyList())).thenAnswer(call -> call.<List<UUID>>getArgument(0).stream()
                .map(id -> new ReviewSummaryResponse(id, 0, null)).toList());
        when(mapper.toPublicHotelResponses(anyList())).thenAnswer(call -> call.<List<Hotel>>getArgument(0).stream().map(this::response).toList());
    }

    @Test
    void searchesEveryPublicHotelWithoutADestinationAndPagesByRank() throws Exception {
        mvc.perform(get(PAGE).param("q", "  yên   tĩnh ").param("size", "2")).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3)).andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.sort").value("RELEVANCE"))
                .andExpect(jsonPath("$.content[0].hotel.id").value(entities.get(2).getId().toString()))
                .andExpect(jsonPath("$.content[0].match.rank").value(1)).andExpect(jsonPath("$.content[0].match.sources[0]").value("ROOM"))
                .andExpect(jsonPath("$.content[1].match.rank").value(2))
                .andExpect(jsonPath("$.search.mode").value("HYBRID")).andExpect(jsonPath("$.search.reranked").value(true))
                .andExpect(jsonPath("$.search.indexRevision").value(7)).andExpect(jsonPath("$.search.modelVersion").value("m1"));
        verify(textSearch).prepare("yên tĩnh", SearchMode.HYBRID, true);
        mvc.perform(get(PAGE).param("q", "yên tĩnh").param("size", "2").param("page", "1").param("sort", "RELEVANCE")).andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1)).andExpect(jsonPath("$.content[0].match.rank").value(3));
    }

    @Test
    void aFilteredHotelNeverReachesTheRanking() throws Exception {
        var closed = entities.get(0);
        closed.setIsActive(false);
        when(offers.match(eq(response(entities.get(2))), any(), anyMap(), any())).thenReturn(Optional.empty());
        mvc.perform(get(PAGE).param("q", "yên tĩnh").param("maxPrice", "101")).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].hotel.id").value(entities.get(1).getId().toString()));

        mvc.perform(get(PAGE).param("q", "yên tĩnh").param("starRatings", "5")).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get(PAGE).param("q", "yên tĩnh").param("guestRatings", "8")).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get(PAGE).param("q", "yên tĩnh").param("amenities", "Hồ bơi")).andExpect(jsonPath("$.totalElements").value(0));
        mvc.perform(get(PAGE).param("q", "yên tĩnh").param("accommodationTypes", "VILLA")).andExpect(jsonPath("$.totalElements").value(0));
        when(amenities.matchingHotels(any(), eq(List.of("POOL")))).thenReturn(java.util.Set.of());
        mvc.perform(get(PAGE).param("q", "yên tĩnh").param("amenityCodes", "POOL")).andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void destinationAndHotelNameStillLimitTheCandidates() throws Exception {
        mvc.perform(get(PAGE).param("q", "yên tĩnh").param("cityName", "Không có")).andExpect(jsonPath("$.totalElements").value(0));
        verify(hotels, never()).getAllApprovedHotels();
        mvc.perform(get(PAGE).param("q", "yên tĩnh").param("hotelName", "Fixture")).andExpect(jsonPath("$.totalElements").value(3));
        verify(hotels, never()).getAllApprovedHotels();
    }

    @ParameterizedTest
    @CsvSource({"q,''", "q,a", "q,'   '", "mode,BEST", "mode,hybrid", "rerank,maybe", "sort,PRICE_ASC", "sort,RATING_DESC", "sort,DEFAULT",
            "size,51", "page,-1", "rooms,0", "minPrice,-1", "amenityCodes,bad"})
    void invalidInputIsRejectedBeforeAnyWork(String name, String value) throws Exception {
        var request = get(PAGE).param(name, value);
        if (!name.equals("q")) request.param("q", "yên tĩnh");
        mvc.perform(request).andExpect(status().isBadRequest());
        verifyNoInteractions(textSearch);
    }

    @Test
    void theQueryLengthLimitIsInclusive() throws Exception {
        mvc.perform(get(PAGE).param("q", "a".repeat(300))).andExpect(status().isOk());
        mvc.perform(get(PAGE).param("q", "a".repeat(301))).andExpect(status().isBadRequest());
        mvc.perform(get(PAGE).param("q", "hồ")).andExpect(status().isOk());
    }

    @ParameterizedTest
    @EnumSource(Reason.class)
    void unavailableSearchHasItsOwnCode(Reason reason) throws Exception {
        when(textSearch.prepare(anyString(), any(), anyBoolean())).thenThrow(new TextSearchUnavailableException(reason));
        mvc.perform(get(PAGE).param("q", "yên tĩnh")).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value(reason.name()));
        verifyNoInteractions(offers);
    }

    @Test
    void switchedOffIsNotReadyAndNormalSearchIsUnaffected() throws Exception {
        when(provider.getIfAvailable()).thenReturn(null);
        mvc.perform(get(PAGE).param("q", "yên tĩnh")).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("SEARCH_NOT_READY"));
        mvc.perform(get(PAGE).param("hotelName", "Fixture")).andExpect(status().isOk());
    }

    @Test
    void withoutATextQueryTheAnswerHasNoNewFieldAndTheOldRulesApply() throws Exception {
        mvc.perform(get(PAGE).param("hotelName", "Fixture").param("sort", "PRICE_ASC")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(7)).andExpect(jsonPath("$.search").doesNotExist())
                .andExpect(jsonPath("$.content[0].length()").value(3)).andExpect(jsonPath("$.content[0].match").doesNotExist())
                .andExpect(jsonPath("$.content[0].hotel.id").value(entities.get(0).getId().toString()));
        mvc.perform(get(PAGE)).andExpect(status().isBadRequest());
        mvc.perform(get(PAGE).param("hotelName", "Fixture").param("sort", "RELEVANCE")).andExpect(status().isBadRequest());
        mvc.perform(get("/hotels/offers").param("q", "yên tĩnh")).andExpect(status().isBadRequest());
        verifyNoInteractions(textSearch);
    }

    private void addHotel(int price, int number) {
        var entity = Hotel.builder().id(new UUID(1, number)).isActive(true).approvedStatus(HotelApprovalStatus.APPROVED).build();
        var response = mock(HotelResponse.class);
        when(response.id()).thenReturn(entity.getId());
        responses.put(entity.getId(), response);
        when(mapper.toSearchCandidateResponseWithFacts(eq(entity), anyList(), anyList())).thenReturn(response);
        when(offers.match(eq(response), any(), anyMap(), any())).thenReturn(Optional.of(
                new RoomOffer(UUID.randomUUID(), 1, BigDecimal.valueOf(price), BigDecimal.valueOf(price), null, null, null, null)));
        entities.add(entity);
    }

    private final Map<UUID, HotelResponse> responses = new HashMap<>();

    private HotelResponse response(Hotel hotel) {
        return responses.get(hotel.getId());
    }

    @Test
    void theRankingSeesOnlyEligibleOffers() throws Exception {
        mvc.perform(get(PAGE).param("q", "yên tĩnh").param("mode", "KEYWORD").param("rerank", "false")).andExpect(status().isOk());
        verify(textSearch).prepare("yên tĩnh", SearchMode.KEYWORD, false);
        verify(textSearch).rank(any(), org.mockito.ArgumentMatchers.argThat(list -> {
            assertThat(list).hasSize(3).allSatisfy(r -> assertThat(r.match()).isNull());
            return true;
        }));
    }
}
