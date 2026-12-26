package com.example.aiagent.itinerary;

import com.example.aiagent.itinerary.PlanningPlaces.Point;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GatewayPlanningPlacesTest {

    private static final String ID = "11111111-1111-4111-8111-111111111111";
    private static final String PLACE = "[{\"id\":\"" + ID + "\",\"name\":\"Dinh I\",\"category\":\"HISTORICAL\",\"theme\":\"HISTORICAL\",\"latitude\":11.9,"
            + "\"longitude\":108.4,\"priority\":3,\"visitMinutes\":60,\"hoursSource\":\"ASSUMED\",\"coverImageUrl\":\"javascript:x\",\"descriptionUrl\":\"https://vi.wikipedia.org/x\","
            + "\"hours\":[[{\"open\":450,\"close\":1050}],[],[],[],[],[],[]]}]";

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private GatewayPlanningPlaces places;
    private volatile String response = PLACE;
    private volatile int status = 200;
    private volatile long delay;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " " + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)
                    + (exchange.getRequestHeaders().containsKey("Authorization") ? " AUTH" : ""));
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        places = new GatewayPlanningPlaces(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), Duration.ofSeconds(1), Duration.ofMillis(400));
    }

    @AfterEach
    void stop() throws Exception {
        places.close();
        server.stop(0);
    }

    @Test
    void readsCandidatesAnonymouslyFromFixedPaths() {
        var place = places.sights(new Point(11.94, 108.45), 20, Set.of(Theme.NATURE), 40).getFirst();
        places.byIds(List.of(UUID.fromString(ID)));

        assertThat(place.name()).isEqualTo("Dinh I");
        assertThat(place.hoursRecorded()).isFalse();
        assertThat(place.coverImageUrl()).as("only https links are kept").isNull();
        assertThat(place.descriptionUrl()).isEqualTo("https://vi.wikipedia.org/x");
        assertThat(requests).containsExactly(
                "GET /places/planning-candidates?latitude=11.94&longitude=108.45&radiusKm=20.0&kind=SIGHT&limit=40&themes=NATURE ",
                "GET /places/planning-candidates?ids=" + ID + " ");
    }

    @Test
    void postsTheMatrixPoints() {
        response = "{\"minutes\":[[0,7],[8,0]],\"kilometers\":[[0.0,2.1],[2.4,0.0]],\"estimated\":[[false,true],[false,false]]}";

        var matrix = places.matrix(List.of(new Point(1, 2), new Point(3, 4)));

        assertThat(matrix.minutes()[1][0]).isEqualTo(8);
        assertThat(matrix.estimated()[0][1]).isTrue();
        assertThat(requests).containsExactly("POST /places/travel-matrix {\"points\":[{\"latitude\":1.0,\"longitude\":2.0},{\"latitude\":3.0,\"longitude\":4.0}]}");
    }

    @Test
    void readsHotelsAndNamedPlacesForTheChat() {
        response = "{\"name\":\"Khách sạn A\",\"address\":{\"city\":\"Huế\",\"latitude\":16.46,\"longitude\":107.59}}";
        assertThat(places.hotel(ID)).isEqualTo(new TripCatalog.Hotel("Khách sạn A", "Huế", new Point(16.46, 107.59)));
        response = "{\"name\":\"Khách sạn A\",\"address\":{\"city\":\"Huế\",\"latitude\":null,\"longitude\":null}}";
        assertThat(places.hotel(ID).point()).isNull();
        response = "{\"items\":[{\"id\":\"" + ID + "\",\"name\":\"Quán B\",\"category\":\"CAFE\",\"latitude\":1.5,\"longitude\":2.5}]}";
        assertThat(places.placesNamed("quán & b")).containsExactly(new TripCatalog.NamedPlace(UUID.fromString(ID), "Quán B", true, new Point(1.5, 2.5)));

        assertThat(requests).containsExactly("GET /api/hotel/hotels/" + ID + " ", "GET /api/hotel/hotels/" + ID + " ", "GET /places/search?limit=50&q=qu%C3%A1n+%26+b ");
        assertThatThrownBy(() -> places.hotel("../../admin")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void readsTheCityNamesOfTheHotelCatalog() {
        response = "[{\"name\":\"Hội An\",\"parentName\":\"Đà Nẵng\"},{\"name\":\"TP. Hồ Chí Minh\"}]";
        assertThat(places.cityNames()).containsExactly("Hội An", "TP. Hồ Chí Minh");
        assertThat(requests).containsExactly("GET /api/hotel/cities ");
        response = "[{\"name\":null}]";
        assertThatThrownBy(() -> places.cityNames()).isInstanceOf(PlanningRejected.class);
    }

    @Test
    void everyFailureIsPlacesUnavailable() {
        var point = new Point(1, 2);
        status = 503;
        assertUnavailable(() -> places.dining(point, 20, 10));
        status = 200;
        response = "{not json";
        assertUnavailable(() -> places.dining(point, 20, 10));
        response = "[{\"id\":\"" + ID + "\"}]";
        assertUnavailable(() -> places.dining(point, 20, 10));
        response = "{\"minutes\":[[0]],\"kilometers\":[[0]],\"estimated\":[[false]]}";
        assertUnavailable(() -> places.matrix(List.of(point, point)));
        response = PLACE;
        delay = 900;
        assertUnavailable(() -> places.dining(point, 20, 10));
        assertThat(requests).as("no retries").hasSize(5);
    }

    private static void assertUnavailable(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(PlanningRejected.class,
                r -> assertThat(r.code()).isEqualTo(PlanningRejected.Code.PLACES_UNAVAILABLE));
    }
}
