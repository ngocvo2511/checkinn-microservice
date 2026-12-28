package com.example.hotelservice.search;

import com.example.hotelservice.config.BusinessSettings;
import com.example.hotelservice.config.SecurityConfig;
import com.example.hotelservice.search.PassageSearch.Passage;
import com.example.hotelservice.search.TextSearchUnavailableException.Reason;
import com.example.hotelservice.security.TokenRevocationService;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Text search is off here, as in the default configuration. */
@WebMvcTest(value = PassageController.class, properties = {
        "spring.cloud.config.enabled=false", "spring.cloud.discovery.enabled=false",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration"})
@Import({SecurityConfig.class, HelpArticles.class})
class PassageEndpointTest {
    private static final UUID HOTEL = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    private static final UUID ROOM = UUID.fromString("00000000-0000-0000-0000-0000000000bb");
    @Autowired MockMvc mvc;
    @MockBean JwtDecoder decoder;
    @MockBean TokenRevocationService revocation;
    @MockBean PassageSearch search;
    @MockBean BusinessSettings settings;

    @Test
    void anyoneReadsTheArticlesWithoutTextSearch() throws Exception {
        mvc.perform(get("/help-articles")).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.articles[0].id").isNotEmpty()).andExpect(jsonPath("$.articles[0].body").isNotEmpty());
        verifyNoInteractions(search);
    }

    @Test
    void returnsPassagesWithoutAMissingTitle() throws Exception {
        when(search.help("điểm thưởng")).thenReturn(List.of(new Passage("help:tich-diem", "HELP", "Tích điểm?", "Bạn được…", 0.8)));
        mvc.perform(get("/help-articles/passages").param("q", "  điểm thưởng ")).andExpect(status().isOk())
                .andExpect(jsonPath("$.passages[0].source").value("help:tich-diem")).andExpect(jsonPath("$.passages[0].score").value(0.8));
        when(search.hotel(HOTEL, ROOM, "thú cưng")).thenReturn(List.of(new Passage("policy:x:0", "POLICY", null, "Không nhận.", 0.5)));
        mvc.perform(get("/hotels/{id}/passages", HOTEL).param("q", "thú cưng").param("roomTypeId", ROOM.toString())).andExpect(status().isOk())
                .andExpect(jsonPath("$.passages[0].type").value("POLICY")).andExpect(jsonPath("$.passages[0].title").doesNotExist());
        verify(search).hotel(HOTEL, ROOM, "thú cưng");
    }

    @Test
    void refusesAQuestionOutsideTheLengthLimits() throws Exception {
        for (String q : new String[]{"", " a ", "a".repeat(301)}) {
            mvc.perform(get("/help-articles/passages").param("q", q)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors.q").isNotEmpty());
            mvc.perform(get("/hotels/{id}/passages", HOTEL).param("q", q)).andExpect(status().isBadRequest());
        }
        mvc.perform(get("/help-articles/passages")).andExpect(status().isBadRequest());
        mvc.perform(get("/hotels/not-an-id/passages").param("q", "hồ bơi")).andExpect(status().isBadRequest());
        verifyNoInteractions(search);
    }

    @Test
    void reportsNotReadyBusyAndHiddenHotels() throws Exception {
        for (var reason : Reason.values()) {
            org.mockito.Mockito.reset(search);
            when(search.help(anyString())).thenThrow(new TextSearchUnavailableException(reason));
            mvc.perform(get("/help-articles/passages").param("q", "điểm")).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value(reason.name()));
        }
        when(search.hotel(any(), any(), anyString())).thenThrow(new EntityNotFoundException("Hotel not found"));
        mvc.perform(get("/hotels/{id}/passages", HOTEL).param("q", "hồ bơi")).andExpect(status().isNotFound());
    }
}
