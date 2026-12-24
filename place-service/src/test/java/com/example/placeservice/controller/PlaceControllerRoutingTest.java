package com.example.placeservice.controller;

import com.example.placeservice.dto.response.PlaceSearchPage;
import com.example.placeservice.service.PlaceCatalogService;
import com.example.placeservice.service.PlaceService;
import com.example.placeservice.service.PlanningDataService;
import com.example.placeservice.enums.PlaceTheme;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The literal /search and /batch routes must win over /{id}. */
class PlaceControllerRoutingTest {

    private PlaceService placeService;
    private PlaceCatalogService catalogService;
    private PlanningDataService planningData;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        placeService = mock(PlaceService.class);
        catalogService = mock(PlaceCatalogService.class);
        planningData = mock(PlanningDataService.class);
        mvc = MockMvcBuilders.standaloneSetup(new PlaceController(placeService, catalogService, planningData)).build();
    }

    @Test
    void searchRouteReachesCatalogService() throws Exception {
        when(catalogService.search("hoi an", null, 5)).thenReturn(new PlaceSearchPage(List.of(), null));

        mvc.perform(get("/places/search").param("q", "hoi an").param("limit", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray());

        verify(catalogService).search("hoi an", null, 5);
        verifyNoInteractions(placeService);
    }

    @Test
    void batchRouteParsesCommaSeparatedIds() throws Exception {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        when(catalogService.batch(anyList())).thenReturn(List.of());

        mvc.perform(get("/places/batch").param("ids", a + "," + b)).andExpect(status().isOk());

        verify(catalogService).batch(List.of(a, b));
        verifyNoInteractions(placeService);
    }

    @Test
    void planningRoutesReachPlanningDataService() throws Exception {
        mvc.perform(get("/places/planning-candidates").param("latitude", "11.9").param("longitude", "108.4")
                .param("kind", "SIGHT").param("themes", "NATURE,BEACH")).andExpect(status().isOk());
        verify(planningData).around(11.9, 108.4, 20.0, PlanningDataService.Kind.SIGHT, Set.of(PlaceTheme.NATURE, PlaceTheme.BEACH), 40);

        UUID id = UUID.randomUUID();
        mvc.perform(get("/places/planning-candidates").param("ids", id.toString())).andExpect(status().isOk());
        verify(planningData).byIds(List.of(id));

        mvc.perform(post("/places/travel-matrix").contentType("application/json")
                .content("{\"points\":[{\"latitude\":1,\"longitude\":2},{\"latitude\":3,\"longitude\":4}]}")).andExpect(status().isOk());
        verify(planningData).matrix(anyList());
        verifyNoInteractions(placeService);
    }
}
