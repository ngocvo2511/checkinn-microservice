package com.example.hotelservice.search;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "hotel.text-search")
public class TextSearchProperties {
    private boolean enabled;
    /** Folder written by docker/fetch-search-model.py. */
    private String modelDir = "/opt/checkinn/search-model";
    private Duration refreshInterval = Duration.ofMinutes(5);
    private int maxConcurrentQueries = 2;
    private Duration queryWait = Duration.ofMillis(500);
}
