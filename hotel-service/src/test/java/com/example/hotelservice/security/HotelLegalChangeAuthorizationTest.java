package com.example.hotelservice.security;

import com.example.hotelservice.Hotel.controller.HotelController;
import com.example.hotelservice.Hotel.controller.HotelLegalChangeController;
import com.example.hotelservice.Hotel.mapper.HotelMapper;
import com.example.hotelservice.Hotel.service.HotelLegalChangeService;
import com.example.hotelservice.Hotel.service.HotelService;
import com.example.hotelservice.Hotel.service.HotelServiceImpl;
import com.example.hotelservice.Hotel.service.LegalChangeReviewRequiredException;
import com.example.hotelservice.config.SecurityConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(value = {HotelLegalChangeController.class, HotelController.class}, properties = {
        "spring.cloud.config.enabled=false", "spring.cloud.discovery.enabled=false",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration"})
@Import(SecurityConfig.class)
class HotelLegalChangeAuthorizationTest {
    private static final UUID HOTEL = UUID.fromString("00000000-0000-0000-0000-000000000021");
    private static final UUID REQUEST = UUID.fromString("00000000-0000-0000-0000-000000000022");
    private static final UUID ACTOR = UUID.fromString("00000000-0000-0000-0000-000000000023");
    @Autowired MockMvc mvc;
    @MockBean JwtDecoder decoder;
    @MockBean TokenRevocationService revocation;
    @MockBean HotelLegalChangeService legalChanges;
    @MockBean HotelService hotels;
    @MockBean HotelMapper hotelMapper;

    @BeforeEach void setUp() {
        when(decoder.decode(anyString())).thenAnswer(call -> Jwt.withTokenValue(call.getArgument(0)).header("alg", "HS256")
                .subject(ACTOR.toString()).claim("role", "admin".equals(call.getArgument(0)) ? "ADMIN" : "OWNER").build());
    }

    @Test void adminQueueAndDecisionsRejectAnonymousAndOwners() throws Exception {
        mvc.perform(get("/hotels/legal-changes/pending")).andExpect(status().isUnauthorized());
        mvc.perform(get("/hotels/legal-changes/pending").header("Authorization", "Bearer owner")).andExpect(status().isForbidden());
        mvc.perform(post("/hotels/legal-changes/" + REQUEST + "/approve").header("Authorization", "Bearer owner")).andExpect(status().isForbidden());
        mvc.perform(post("/hotels/legal-changes/" + REQUEST + "/reject").header("Authorization", "Bearer owner")
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"x\"}")).andExpect(status().isForbidden());
        verifyNoInteractions(legalChanges);
    }

    @Test void adminDecisionsUseTheVerifiedRole() throws Exception {
        mvc.perform(get("/hotels/legal-changes/pending").header("Authorization", "Bearer admin")).andExpect(status().isOk());
        verify(legalChanges).pending(true);
        mvc.perform(post("/hotels/legal-changes/" + REQUEST + "/approve").header("Authorization", "Bearer admin")).andExpect(status().isOk());
        verify(legalChanges).approve(REQUEST, ACTOR, true);
        mvc.perform(post("/hotels/legal-changes/" + REQUEST + "/reject").header("Authorization", "Bearer admin")
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Synthetic reason\"}")).andExpect(status().isOk());
        verify(legalChanges).reject(REQUEST, "Synthetic reason", ACTOR, true);
    }

    @Test void ownerProposalUsesThePrincipalAndMultipartFields() throws Exception {
        mvc.perform(multipart("/hotels/" + HOTEL + "/legal-changes")
                        .file(new MockMultipartFile("businessLicense", "new.pdf", "application/pdf", new byte[]{1}))
                        .param("taxId", "TAX-NEW").header("Authorization", "Bearer owner").header("X-User-Id", UUID.randomUUID()))
                .andExpect(status().isOk());
        verify(legalChanges).propose(eq(HOTEL), eq(ACTOR),
                eq(new HotelLegalChangeService.Fields(null, "TAX-NEW", null, null)),
                argThat(docs -> docs.businessLicense() != null && docs.operationLicense() == null));
    }

    @Test void proposalRequiresAuthenticationAndNonOwnerGetsForbidden() throws Exception {
        mvc.perform(multipart("/hotels/" + HOTEL + "/legal-changes").param("taxId", "TAX-NEW")).andExpect(status().isUnauthorized());
        mvc.perform(get("/hotels/" + HOTEL + "/legal-changes")).andExpect(status().isUnauthorized());
        when(legalChanges.propose(any(), any(), any(), any())).thenThrow(new AccessDeniedException("not owner"));
        mvc.perform(multipart("/hotels/" + HOTEL + "/legal-changes").param("taxId", "TAX-NEW").header("Authorization", "Bearer owner"))
                .andExpect(status().isForbidden());
    }

    @Test void legacyLegalUpdateOfApprovedHotelReturnsTheReviewCode() throws Exception {
        when(hotels.updateHotel(eq(HOTEL), any(), eq(ACTOR))).thenThrow(new LegalChangeReviewRequiredException());
        mvc.perform(put("/hotels/" + HOTEL).header("Authorization", "Bearer owner")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"taxId\":\"TAX-NEW\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LEGAL_CHANGE_REVIEW_REQUIRED"));
    }

    @Test void rejectWithoutAReasonIsBadRequestForAnAdminAndForbiddenForOthers() throws Exception {
        var validating = mock(HotelServiceImpl.class, CALLS_REAL_METHODS);
        doAnswer(call -> {
            validating.rejectHotel(call.getArgument(0), call.getArgument(1), call.getArgument(2));
            return null;
        }).when(hotels).rejectHotel(any(), any(), any());
        for (String body : new String[]{"{}", "{\"note\":\"\"}", "{\"note\":\"   \"}", "{\"note\":\"" + "a".repeat(1001) + "\"}"}) {
            mvc.perform(post("/hotels/" + HOTEL + "/reject").header("Authorization", "Bearer admin")
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
        clearInvocations(hotels);
        mvc.perform(post("/hotels/" + HOTEL + "/reject").header("Authorization", "Bearer owner")
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        verifyNoInteractions(hotels);
    }

    @Test void rejectForwardsTheRevisionAndToleratesLegacyClients() throws Exception {
        mvc.perform(post("/hotels/" + HOTEL + "/reject").param("revision", "7").header("Authorization", "Bearer admin")
                .contentType(MediaType.APPLICATION_JSON).content("{\"approve\":false,\"note\":\"Synthetic\"}")).andExpect(status().isOk());
        verify(hotels).rejectHotel(HOTEL, 7L, "Synthetic");
        mvc.perform(post("/hotels/" + HOTEL + "/reject").header("Authorization", "Bearer admin")
                .contentType(MediaType.APPLICATION_JSON).content("{\"approve\":false,\"note\":\"Synthetic\"}")).andExpect(status().isOk());
        verify(hotels).rejectHotel(HOTEL, null, "Synthetic");
    }
}
