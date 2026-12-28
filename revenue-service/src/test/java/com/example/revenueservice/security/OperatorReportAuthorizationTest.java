package com.example.revenueservice.security;

import com.example.revenueservice.controller.OperatorRevenueController;
import com.example.revenueservice.dto.*;
import com.example.revenueservice.service.OperatorRevenueService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(value = OperatorRevenueController.class, properties = {"spring.cloud.config.enabled=false", "spring.cloud.discovery.enabled=false"})
@org.springframework.context.annotation.Import(SecurityConfig.class)
class OperatorReportAuthorizationTest {
    static final String ME = "operator-1", OTHER = "6f1b2c3d-1111-4222-8333-444455556666";
    static final String RANGE = "?from=2027-03-01&to=2027-03-31";
    @Autowired MockMvc mvc;
    @MockBean JwtDecoder decoder;
    @MockBean TokenRevocationService revocation;
    @MockBean OperatorRevenueService service;

    @BeforeEach void setup() {
        when(decoder.decode(anyString())).thenAnswer(call -> Jwt.withTokenValue(call.getArgument(0)).header("alg", "HS256")
                .subject(ME).claim("role", call.getArgument(0).toString().toUpperCase()).build());
    }

    OperatorRevenueResponse response(String vertical) {
        return new OperatorRevenueResponse(vertical, ME, LocalDate.parse("2027-03-01"), LocalDate.parse("2027-03-31"), GroupBy.DAY,
                0, 0, 0, new BigDecimal("0.10"), 0, 0, 0, List.of(), List.of());
    }

    @Test void transportOperatorReadsOwnBusReportWithSubjectAsOperator() throws Exception {
        when(service.revenue(any(), any(), any(), any(), any())).thenReturn(response("BUS"));
        mvc.perform(get("/api/reports/operator/revenue" + RANGE + "&groupBy=month").header("Authorization", "Bearer transport_operator"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.vertical").value("BUS"));
        verify(service).revenue(eq(Vertical.BUS), eq(ME), eq(LocalDate.parse("2027-03-01")), eq(LocalDate.parse("2027-03-31")), eq(GroupBy.MONTH));
    }

    @Test void tourOperatorSummaryUsesTourVertical() throws Exception {
        mvc.perform(get("/api/reports/operator/summary" + RANGE + "&operatorId=" + ME).header("Authorization", "Bearer tour_operator"))
                .andExpect(status().isOk());
        verify(service).summary(eq(Vertical.TOUR), eq(ME), any(), any());
    }

    @Test void operatorCannotPassAnotherOperatorId() throws Exception {
        mvc.perform(get("/api/reports/operator/revenue" + RANGE + "&operatorId=" + OTHER).header("Authorization", "Bearer tour_operator"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/reports/operator/summary" + RANGE + "&operatorId=" + OTHER).header("Authorization", "Bearer transport_operator"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @Test void otherRolesAreForbidden() throws Exception {
        for (String role : List.of("owner", "customer", "admin")) {
            mvc.perform(get("/api/reports/operator/revenue" + RANGE).header("Authorization", "Bearer " + role)).andExpect(status().isForbidden());
        }
        verifyNoInteractions(service);
    }

    @Test void anonymousAndRevokedAreUnauthorized() throws Exception {
        when(decoder.decode("revoked")).thenThrow(new BadJwtException("revoked"));
        mvc.perform(get("/api/reports/operator/revenue" + RANGE)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/reports/operator/revenue" + RANGE).header("Authorization", "Bearer revoked")).andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }

    @Test void invalidRangeOrGroupingIs400() throws Exception {
        when(service.revenue(any(), any(), any(), any(), any())).thenThrow(new IllegalArgumentException("Invalid date range"));
        mvc.perform(get("/api/reports/operator/revenue?from=2027-03-31&to=2027-03-01").header("Authorization", "Bearer tour_operator"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/reports/operator/revenue" + RANGE + "&groupBy=week").header("Authorization", "Bearer tour_operator"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/reports/operator/revenue?from=bad&to=2027-03-01").header("Authorization", "Bearer tour_operator"))
                .andExpect(status().isBadRequest());
    }

    @Test void providerOutageIs503() throws Exception {
        when(service.summary(any(), any(), any(), any())).thenThrow(new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE));
        mvc.perform(get("/api/reports/operator/summary" + RANGE).header("Authorization", "Bearer tour_operator"))
                .andExpect(status().isServiceUnavailable());
    }

    @Test void adminReadsAnyOperatorReport() throws Exception {
        when(service.revenue(any(), any(), any(), any(), any())).thenReturn(response("TOUR"));
        mvc.perform(get("/api/reports/admin/operators/" + OTHER + "/revenue" + RANGE + "&vertical=tour").header("Authorization", "Bearer admin"))
                .andExpect(status().isOk());
        verify(service).revenue(eq(Vertical.TOUR), eq(OTHER), any(), any(), any());
    }

    @Test void adminOperatorReportNeedsValidVertical() throws Exception {
        mvc.perform(get("/api/reports/admin/operators/" + OTHER + "/revenue" + RANGE + "&vertical=HOTEL").header("Authorization", "Bearer admin"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/reports/admin/operators/" + OTHER + "/revenue" + RANGE).header("Authorization", "Bearer admin"))
                .andExpect(status().isBadRequest());
    }

    @Test void adminOperatorIdMustBeUuid() throws Exception {
        mvc.perform(get("/api/reports/admin/operators/not-a-uuid/revenue" + RANGE + "&vertical=BUS").header("Authorization", "Bearer admin"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test void nonAdminsCannotUseAdminEndpoints() throws Exception {
        for (String role : List.of("transport_operator", "tour_operator", "owner", "customer")) {
            mvc.perform(get("/api/reports/admin/operators/" + OTHER + "/revenue" + RANGE + "&vertical=BUS").header("Authorization", "Bearer " + role))
                    .andExpect(status().isForbidden());
            mvc.perform(get("/api/reports/admin/verticals" + RANGE).header("Authorization", "Bearer " + role)).andExpect(status().isForbidden());
        }
        verifyNoInteractions(service);
    }

    @Test void adminVerticalsReturnsUnavailableLine() throws Exception {
        when(service.verticals(any(), any())).thenReturn(new VerticalSummaryResponse(LocalDate.parse("2027-03-01"), LocalDate.parse("2027-03-31"),
                new BigDecimal("0.10"), List.of(new VerticalSummaryResponse.Line("HOTEL", false, 10L, 1L, 9L, false),
                new VerticalSummaryResponse.Line("BUS", true, null, null, null, false))));
        mvc.perform(get("/api/reports/admin/verticals" + RANGE).header("Authorization", "Bearer admin"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.verticals[1].unavailable").value(true))
                .andExpect(jsonPath("$.verticals[1].revenue").value(org.hamcrest.Matchers.nullValue()));
    }
}
