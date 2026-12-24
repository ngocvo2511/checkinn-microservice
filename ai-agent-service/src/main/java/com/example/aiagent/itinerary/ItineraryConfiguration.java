package com.example.aiagent.itinerary;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.URI;
import java.time.Duration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ItineraryConfiguration.Search.class)
class ItineraryConfiguration {

    /** Search effort; the defaults come from the tuning run in {@code Docs/itinerary/EXPERIMENT_REPORT.md}. */
    @ConfigurationProperties(prefix = "checkinn.itinerary.search", ignoreUnknownFields = false)
    record Search(@DefaultValue("100") int population, @DefaultValue("200") int generations, @DefaultValue("0.2") double mutationRate,
                  @DefaultValue("50") int stagnationLimit, @DefaultValue("2s") Duration timeLimit) {
    }

    @Bean(destroyMethod = "close")
    GatewayPlanningPlaces planningPlaces(@Value("${checkinn.read-tools.gateway-origin:http://127.0.0.1:8080}") URI gatewayOrigin,
                                         @Value("${checkinn.read-tools.connect-timeout:PT3S}") Duration connectTimeout) {
        return new GatewayPlanningPlaces(gatewayOrigin, connectTimeout, Duration.ofSeconds(8));
    }

    @Bean(destroyMethod = "close")
    ItineraryService itineraryService(PlanningPlaces places, Search search) {
        return new ItineraryService(places, new GeneticPlanner.Settings(search.population(), search.generations(), search.mutationRate(),
                search.stagnationLimit(), search.timeLimit()), PlannerWeights.DEFAULT);
    }
}
