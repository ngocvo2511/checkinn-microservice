package com.example.placeservice.service.osrm;

import com.example.placeservice.dto.osrm.Coordinate;
import com.example.placeservice.dto.osrm.OsrmTableResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class OsrmRoutingClientTest {

    private RestTemplate restTemplate;
    private RestTemplateBuilder restTemplateBuilder;
    private OsrmRoutingClient client;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        restTemplate = mock(RestTemplate.class);
        restTemplateBuilder = mock(RestTemplateBuilder.class);
        when(restTemplateBuilder.requestFactory(any(java.util.function.Supplier.class))).thenReturn(restTemplateBuilder);
        when(restTemplateBuilder.setConnectTimeout(any())).thenReturn(restTemplateBuilder);
        when(restTemplateBuilder.setReadTimeout(any())).thenReturn(restTemplateBuilder);
        when(restTemplateBuilder.build()).thenReturn(restTemplate);

        client = new OsrmRoutingClient("http://localhost:5000", 1500, true, restTemplateBuilder);
    }

    @Test
    void computeTable_WhenSuccessful_ReturnsParsedResponse() {
        Coordinate origin = new Coordinate(21.0285, 105.8542);
        Coordinate dest1 = new Coordinate(21.0300, 105.8500);

        OsrmTableResponse mockResponse = OsrmTableResponse.builder()
                .code("Ok")
                .distances(List.of(List.of(0.0, 1500.0)))
                .durations(List.of(List.of(0.0, 300.0)))
                .build();

        when(restTemplate.getForEntity(anyString(), eq(OsrmTableResponse.class)))
                .thenReturn(new ResponseEntity<>(mockResponse, HttpStatus.OK));

        Optional<OsrmTableResponse> response = client.computeTable(origin, List.of(dest1));

        assertThat(response).isPresent();
        assertThat(response.get().getCode()).isEqualTo("Ok");
        assertThat(response.get().getDistances().getFirst()).containsExactly(0.0, 1500.0);
        assertThat(response.get().getDurations().getFirst()).containsExactly(0.0, 300.0);
    }

    @Test
    void computeTable_WhenTimeoutOrException_ReturnsEmptyOptional() {
        Coordinate origin = new Coordinate(21.0285, 105.8542);
        Coordinate dest1 = new Coordinate(21.0300, 105.8500);

        when(restTemplate.getForEntity(anyString(), eq(OsrmTableResponse.class)))
                .thenThrow(new ResourceAccessException("Read timed out", new SocketTimeoutException()));

        Optional<OsrmTableResponse> response = client.computeTable(origin, List.of(dest1));

        assertThat(response).isEmpty();
    }

    @Test
    void computeTable_WhenDisabled_ReturnsEmptyOptionalWithoutNetworkCall() {
        OsrmRoutingClient disabledClient = new OsrmRoutingClient("http://localhost:5000", 1500, false, restTemplateBuilder);

        Coordinate origin = new Coordinate(21.0285, 105.8542);
        Coordinate dest1 = new Coordinate(21.0300, 105.8500);

        Optional<OsrmTableResponse> response = disabledClient.computeTable(origin, List.of(dest1));

        assertThat(response).isEmpty();
        verifyNoInteractions(restTemplate);
    }

    @Test
    void computeTable_WhenChunkedBatchLacksDurations_ReturnsEmptyOptional() {
        Coordinate origin = new Coordinate(21.0285, 105.8542);
        List<Coordinate> destinations = new java.util.ArrayList<>();
        for (int i = 0; i < 60; i++) {
            destinations.add(new Coordinate(21.03 + i * 0.001, 105.85));
        }
        List<Double> row = new java.util.ArrayList<>(java.util.Collections.nCopies(51, 1000.0));
        OsrmTableResponse withoutDurations = OsrmTableResponse.builder()
                .code("Ok")
                .distances(List.of(row))
                .build();
        when(restTemplate.getForEntity(anyString(), eq(OsrmTableResponse.class)))
                .thenReturn(new ResponseEntity<>(withoutDurations, HttpStatus.OK));

        assertThat(client.computeTable(origin, destinations)).isEmpty();
    }

    @Test
    void computeMatrix_RequestsAllPairsInOneCall() {
        OsrmTableResponse body = OsrmTableResponse.builder().code("Ok")
                .distances(List.of(List.of(0.0, 1.0), List.of(1.0, 0.0))).durations(List.of(List.of(0.0, 1.0), List.of(1.0, 0.0))).build();
        when(restTemplate.getForEntity(anyString(), eq(OsrmTableResponse.class))).thenReturn(new ResponseEntity<>(body, HttpStatus.OK));

        assertThat(client.computeMatrix(List.of(new Coordinate(1.0, 2.0), new Coordinate(3.0, 4.0)))).contains(body);

        verify(restTemplate).getForEntity("http://localhost:5000/table/v1/driving/2.000000,1.000000;4.000000,3.000000?annotations=distance,duration",
                OsrmTableResponse.class);
    }

    @Test
    void computeMatrix_WhenTimeout_ReturnsEmpty() {
        when(restTemplate.getForEntity(anyString(), eq(OsrmTableResponse.class)))
                .thenThrow(new org.springframework.web.client.ResourceAccessException("Read timed out"));

        assertThat(client.computeMatrix(List.of(new Coordinate(1.0, 2.0), new Coordinate(3.0, 4.0)))).isEmpty();
    }
}
