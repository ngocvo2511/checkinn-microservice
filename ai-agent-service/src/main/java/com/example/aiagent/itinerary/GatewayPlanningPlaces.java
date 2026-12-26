package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.PlanningProblem.Window;
import com.example.aiagent.itinerary.PlanningRejected.Code;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.util.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Reads fixed public resources through the trusted Gateway origin: planning candidates, place names, destinations and hotels
 * (GET) and the travel matrix (POST, a read with a body). Anonymous by construction: no credentials, cookies, proxy, redirects or retries.
 */
public final class GatewayPlanningPlaces implements PlanningPlaces, TripCatalog, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(GatewayPlanningPlaces.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_BODY_BYTES = 1024 * 1024;
    private static final String CANDIDATES = "/places/planning-candidates";
    private static final String MATRIX = "/places/travel-matrix";

    private final URI origin;
    private final Duration timeout;
    private final CloseableHttpClient client;

    public GatewayPlanningPlaces(URI origin, Duration connectTimeout, Duration timeout) {
        if (origin == null || !Set.of("http", "https").contains(origin.getScheme()) || origin.getHost() == null
                || origin.getRawUserInfo() != null || origin.getRawQuery() != null || origin.getRawFragment() != null
                || !(origin.getRawPath().isEmpty() || origin.getRawPath().equals("/"))) {
            throw new IllegalArgumentException("Invalid trusted Gateway origin");
        }
        this.origin = origin;
        this.timeout = timeout;
        var pool = PoolingHttpClientConnectionManagerBuilder.create().setMaxConnTotal(8).setMaxConnPerRoute(8)
                .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(Timeout.of(connectTimeout))
                        .setSocketTimeout(Timeout.of(timeout)).build()).build();
        this.client = HttpClients.custom().setConnectionManager(pool).disableAutomaticRetries().disableRedirectHandling()
                .disableCookieManagement().disableAuthCaching().disableContentCompression().build();
    }

    @Override
    public List<PlanningPlace> sights(Point center, double radiusKm, Set<Theme> interests, int limit) {
        String themes = interests.isEmpty() ? "" : "&themes=" + interests.stream().map(Theme::name).collect(Collectors.joining(","));
        return places(area(center, radiusKm, "SIGHT", limit) + themes);
    }

    @Override
    public List<PlanningPlace> dining(Point center, double radiusKm, int limit) {
        return places(area(center, radiusKm, "DINING", limit));
    }

    @Override
    public List<PlanningPlace> byIds(Collection<UUID> ids) {
        if (ids.isEmpty()) return List.of();
        return places("?ids=" + ids.stream().map(UUID::toString).collect(Collectors.joining(",")));
    }

    @Override
    public TravelMatrix matrix(List<Point> points) {
        var body = JSON.createObjectNode();
        var list = body.putArray("points");
        points.forEach(p -> list.addObject().put("latitude", p.latitude()).put("longitude", p.longitude()));
        var post = new HttpPost(origin.resolve(MATRIX));
        post.setEntity(new StringEntity(body.toString(), ContentType.APPLICATION_JSON));
        JsonNode root = exchange(post);
        int n = points.size();
        var minutes = new int[n][n];
        var kilometers = new double[n][n];
        var estimated = new boolean[n][n];
        if (root.path("minutes").size() != n || root.path("kilometers").size() != n || root.path("estimated").size() != n) throw invalid();
        for (int i = 0; i < n; i++) {
            JsonNode rowMinutes = root.path("minutes").get(i);
            JsonNode rowKm = root.path("kilometers").get(i);
            JsonNode rowEstimated = root.path("estimated").get(i);
            if (rowMinutes.size() != n || rowKm.size() != n || rowEstimated.size() != n) throw invalid();
            for (int j = 0; j < n; j++) {
                if (!rowMinutes.get(j).isInt() || rowMinutes.get(j).intValue() < 0 || !rowKm.get(j).isNumber() || !rowEstimated.get(j).isBoolean()) throw invalid();
                minutes[i][j] = rowMinutes.get(j).intValue();
                kilometers[i][j] = rowKm.get(j).doubleValue();
                estimated[i][j] = rowEstimated.get(j).booleanValue();
            }
        }
        return new TravelMatrix(minutes, kilometers, estimated);
    }

    @Override
    public List<Destination> destinations(String name) {
        JsonNode root = exchange(new HttpGet(origin.resolve("/api/hotel/cities/search/locations?query=" + encoded(name))));
        if (!root.isArray()) throw invalid();
        var found = new ArrayList<Destination>();
        for (JsonNode node : root) {
            if (!node.path("name").isTextual()) throw invalid();
            found.add(new Destination(node.path("name").textValue(), node.path("parentName").textValue(), "CITY".equals(node.path("type").textValue()), point(node)));
        }
        return found;
    }

    /** Names of every city of the hotel catalog. */
    public List<String> cityNames() {
        JsonNode root = exchange(new HttpGet(origin.resolve("/api/hotel/cities")));
        if (!root.isArray()) throw invalid();
        var names = new ArrayList<String>();
        for (JsonNode node : root) {
            if (!node.path("name").isTextual()) throw invalid();
            names.add(node.path("name").textValue());
        }
        return names;
    }

    @Override
    public Hotel hotel(String hotelId) {
        JsonNode root = exchange(new HttpGet(origin.resolve("/api/hotel/hotels/" + UUID.fromString(hotelId))));
        if (!root.path("name").isTextual()) throw invalid();
        return new Hotel(root.path("name").textValue(), root.path("address").path("city").textValue(), point(root.path("address")));
    }

    @Override
    public List<NamedPlace> placesNamed(String text) {
        JsonNode items = exchange(new HttpGet(origin.resolve("/places/search?limit=50&q=" + encoded(text)))).path("items");
        if (!items.isArray()) throw invalid();
        var found = new ArrayList<NamedPlace>();
        for (JsonNode node : items) {
            Point point = point(node);
            String category = node.path("category").asText();
            if (point == null || !node.path("name").isTextual() || !node.path("id").isTextual()) throw invalid();
            found.add(new NamedPlace(UUID.fromString(node.path("id").textValue()), node.path("name").textValue(),
                    category.equals("RESTAURANT") || category.equals("CAFE"), point));
        }
        return found;
    }

    private static Point point(JsonNode node) {
        return node.path("latitude").isNumber() && node.path("longitude").isNumber()
                ? new Point(node.path("latitude").doubleValue(), node.path("longitude").doubleValue()) : null;
    }

    private static String encoded(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    private static String area(Point center, double radiusKm, String kind, int limit) {
        return "?latitude=" + center.latitude() + "&longitude=" + center.longitude() + "&radiusKm=" + radiusKm + "&kind=" + kind + "&limit=" + limit;
    }

    private List<PlanningPlace> places(String query) {
        JsonNode root = exchange(new HttpGet(origin.resolve(CANDIDATES + query)));
        if (!root.isArray() || root.size() > 80) throw invalid();
        var places = new ArrayList<PlanningPlace>();
        try {
            for (JsonNode node : root) places.add(place(node));
        } catch (RuntimeException unexpected) {
            throw invalid();
        }
        return places;
    }

    private static PlanningPlace place(JsonNode node) {
        var hours = new ArrayList<List<Window>>();
        for (JsonNode day : node.path("hours")) {
            var windows = new ArrayList<Window>();
            for (JsonNode window : day) windows.add(new Window(window.path("open").intValue(), window.path("close").intValue()));
            hours.add(List.copyOf(windows));
        }
        String name = node.path("name").textValue();
        String category = node.path("category").textValue();
        int visit = node.path("visitMinutes").intValue();
        if (hours.size() != 7 || name == null || name.isBlank() || category == null || visit < 1 || visit > 1440
                || !node.path("latitude").isNumber() || !node.path("longitude").isNumber()) throw new IllegalArgumentException();
        Theme theme = node.hasNonNull("theme") ? Theme.valueOf(node.path("theme").textValue()) : null;
        return new PlanningPlace(UUID.fromString(node.path("id").textValue()), name, category, theme, node.path("latitude").doubleValue(),
                node.path("longitude").doubleValue(), node.path("priority").intValue(), visit, "RECORDED".equals(node.path("hoursSource").textValue()),
                link(node.path("coverImageUrl")), link(node.path("descriptionUrl")), List.copyOf(hours));
    }

    private static String link(JsonNode node) {
        String value = node.textValue();
        return value != null && value.startsWith("https://") && value.length() <= 1000 ? value : null;
    }

    private JsonNode exchange(HttpUriRequestBase request) {
        request.setConfig(RequestConfig.custom().setRedirectsEnabled(false).setAuthenticationEnabled(false)
                .setConnectionRequestTimeout(Timeout.of(timeout)).setResponseTimeout(Timeout.of(timeout)).build());
        request.setHeader("Accept", "application/json");
        request.setHeader("Accept-Encoding", "identity");
        request.setHeader("X-Request-ID", UUID.randomUUID().toString());
        try {
            return client.execute(request, response -> {
                var entity = response.getEntity();
                if (response.getCode() != 200 || entity == null) {
                    request.cancel();
                    log.warn("itinerary_places outcome=UNAVAILABLE status={}", response.getCode());
                    throw new PlanningRejected(Code.PLACES_UNAVAILABLE);
                }
                byte[] body = entity.getContent().readNBytes(MAX_BODY_BYTES + 1);
                if (body.length > MAX_BODY_BYTES) {
                    request.cancel();
                    throw invalid();
                }
                return JSON.readTree(body);
            });
        } catch (IOException failure) {
            log.warn("itinerary_places outcome=UNAVAILABLE category={}", failure.getClass().getSimpleName());
            throw new PlanningRejected(Code.PLACES_UNAVAILABLE);
        }
    }

    private static PlanningRejected invalid() {
        log.warn("itinerary_places outcome=INVALID_RESPONSE");
        return new PlanningRejected(Code.PLACES_UNAVAILABLE);
    }

    @Override
    public void close() throws IOException {
        client.close();
    }
}
