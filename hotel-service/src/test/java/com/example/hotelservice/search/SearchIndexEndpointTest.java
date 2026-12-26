package com.example.hotelservice.search;

import com.example.hotelservice.config.SecurityConfig;
import com.example.hotelservice.security.TokenRevocationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(value = SearchIndexController.class, properties = {
        "hotel.text-search.enabled=true", "spring.cloud.config.enabled=false", "spring.cloud.discovery.enabled=false",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration"})
@Import(SecurityConfig.class)
class SearchIndexEndpointTest {
    @Autowired MockMvc mvc;
    @MockBean JwtDecoder decoder;
    @MockBean TokenRevocationService revocation;
    @MockBean SearchIndexJob job;

    @BeforeEach
    void setUp() {
        when(decoder.decode(anyString())).thenAnswer(call -> Jwt.withTokenValue(call.getArgument(0)).header("alg", "HS256")
                .subject("00000000-0000-0000-0000-000000000092").claim("role", call.<String>getArgument(0).toUpperCase()).build());
        when(job.status()).thenReturn(new SearchIndexJob.Status(true, false, true, 7, "m1", null, 3, 40, null));
    }

    @Test
    void administratorSeesTheStatusAndStartsARebuild() throws Exception {
        mvc.perform(get("/admin/search-index").header("Authorization", "Bearer admin")).andExpect(status().isOk())
                .andExpect(jsonPath("$.keywordReady").value(true)).andExpect(jsonPath("$.semanticReady").value(false))
                .andExpect(jsonPath("$.revision").value(7)).andExpect(jsonPath("$.entries").value(40));
        mvc.perform(post("/admin/search-index/rebuild").header("Authorization", "Bearer admin")).andExpect(status().isAccepted());
        verify(job).requestRebuild();
    }

    @Test
    void ownersGuestsAndAnonymousCallersAreRefused() throws Exception {
        for (String role : new String[]{"owner", "customer", "hotel_owner"}) {
            mvc.perform(get("/admin/search-index").header("Authorization", "Bearer " + role)).andExpect(status().isForbidden());
            mvc.perform(post("/admin/search-index/rebuild").header("Authorization", "Bearer " + role)).andExpect(status().isForbidden());
        }
        mvc.perform(get("/admin/search-index")).andExpect(status().isUnauthorized());
        mvc.perform(post("/admin/search-index/rebuild")).andExpect(status().isUnauthorized());
        verify(job, never()).requestRebuild();
    }
}
