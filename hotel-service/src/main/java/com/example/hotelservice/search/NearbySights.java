package com.example.hotelservice.search;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.client.loadbalancer.LoadBalancerClient;
import org.springframework.cloud.client.loadbalancer.LoadBalancerInterceptor;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/** Describes the sights around a hotel, from the catalogue of place-service (never a paid provider). */
@Slf4j
@Component
@ConditionalOnProperty("hotel.text-search.enabled")
public class NearbySights {
    static final int MAX_SIGHTS = 10;
    private static final int CANDIDATES = 40;
    private static final double RADIUS_KM = 3;
    private static final double EARTH_RADIUS_KM = 6371;
    // Sights rarely change, so most refreshes should not call place-service at all.
    private static final Duration REUSE = Duration.ofHours(6);

    record Sight(String name, String theme, Double latitude, Double longitude) {}

    private record Position(double latitude, double longitude) {}

    private record Known(Optional<String> sentence, Instant readAt) {}

    private record Measured(Sight sight, double km) {}

    private final RestClient places;
    private final Clock clock;
    private final Map<Position, Known> known = new ConcurrentHashMap<>();

    @Autowired
    public NearbySights(LoadBalancerClient loadBalancer) {
        this(RestClient.builder().baseUrl("http://place-service").requestFactory(timeouts())
                .requestInterceptor(new LoadBalancerInterceptor(loadBalancer)).build(), Clock.systemUTC());
    }

    NearbySights(RestClient places, Clock clock) {
        this.places = places;
        this.clock = clock;
    }

    /** Empty when no sight is near. Throws when place-service cannot answer, so the caller can keep the old text. */
    public Optional<String> describe(double latitude, double longitude) {
        var position = new Position(latitude, longitude);
        var earlier = known.get(position);
        if (earlier != null && earlier.readAt().plus(REUSE).isAfter(clock.instant())) return earlier.sentence();
        var sights = places.get().uri(uri -> uri.path("/places/planning-candidates").queryParam("latitude", latitude)
                        .queryParam("longitude", longitude).queryParam("radiusKm", RADIUS_KM)
                        .queryParam("kind", "SIGHT").queryParam("limit", CANDIDATES).build())
                .retrieve().body(new ParameterizedTypeReference<List<Sight>>() {});
        if (sights == null) throw new RestClientException("Empty answer from place-service");
        var sentence = sentence(position, sights);
        known.put(position, new Known(sentence, clock.instant()));
        return sentence;
    }

    private static Optional<String> sentence(Position hotel, List<Sight> sights) {
        var usable = sights.stream().filter(s -> s.name() != null && !s.name().isBlank() && s.latitude() != null && s.longitude() != null)
                .map(s -> new Measured(s, km(hotel, s))).toList();
        var chosen = new ArrayList<>(usable.stream().limit(MAX_SIGHTS).toList());
        var beach = usable.stream().filter(m -> "BEACH".equals(m.sight().theme())).min(Comparator.comparingDouble(Measured::km));
        // Being near the sea is a common wish, so the nearest beach is named even if better known sights push it out.
        if (beach.isPresent() && !chosen.contains(beach.get())) chosen.set(chosen.size() - 1, beach.get());
        if (chosen.isEmpty()) return Optional.empty();
        String names = chosen.stream().sorted(Comparator.comparingDouble(Measured::km).thenComparing(m -> m.sight().name()))
                .map(m -> m.sight().name() + " (" + ("BEACH".equals(m.sight().theme()) ? "bãi biển, " : "") + distance(m.km()) + ")")
                .collect(Collectors.joining(", "));
        return Optional.of((beach.isPresent() ? "Gần biển. " : "") + "Địa điểm lân cận: " + names + ".");
    }

    static String distance(double km) {
        long metres = Math.max(1, Math.round(km * 10)) * 100;
        return metres < 1000 ? metres + " m" : String.format(Locale.forLanguageTag("vi"), "%.1f km", metres / 1000.0);
    }

    private static double km(Position hotel, Sight sight) {
        double lat1 = Math.toRadians(hotel.latitude());
        double lat2 = Math.toRadians(sight.latitude());
        double dLat = lat2 - lat1;
        double dLng = Math.toRadians(sight.longitude() - hotel.longitude());
        double a = Math.pow(Math.sin(dLat / 2), 2) + Math.cos(lat1) * Math.cos(lat2) * Math.pow(Math.sin(dLng / 2), 2);
        return 2 * EARTH_RADIUS_KM * Math.asin(Math.sqrt(a));
    }

    private static SimpleClientHttpRequestFactory timeouts() {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(5));
        return factory;
    }
}
