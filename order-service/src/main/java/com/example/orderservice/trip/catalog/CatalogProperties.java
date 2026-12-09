package com.example.orderservice.trip.catalog;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties(prefix = "order.catalog")
public record CatalogProperties(
        @DefaultValue("http://place-service") String placeUri,
        @DefaultValue("http://hotel-service") String hotelUri,
        @DefaultValue("http://transport-service") String transportUri,
        @DefaultValue("http://tour-service") String tourUri,
        @DefaultValue("1s") Duration connectTimeout,
        @DefaultValue("3s") Duration readTimeout) {
}
