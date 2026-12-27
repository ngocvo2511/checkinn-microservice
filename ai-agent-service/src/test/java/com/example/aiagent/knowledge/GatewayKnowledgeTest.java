package com.example.aiagent.knowledge;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GatewayKnowledgeTest {
    private static final String HOTEL = "11111111-1111-4111-8111-111111111111";
    private static final Duration SECOND = Duration.ofSeconds(1);
    private final AtomicReference<URI> asked = new AtomicReference<>();
    private HttpServer server;
    private GatewayKnowledge knowledge;
    private volatile int status = 200;
    private volatile long delay;
    private volatile String body = "{\"passages\":[{\"source\":\"help:a\",\"type\":\"HELP\",\"title\":\"A\",\"content\":\"B\",\"score\":0.7,\"later\":1}]}";

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            asked.set(exchange.getRequestURI());
            assertThat(exchange.getRequestHeaders()).doesNotContainKeys("Authorization", "Cookie");
            try { Thread.sleep(delay); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        knowledge = new GatewayKnowledge(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), SECOND);
    }

    @AfterEach
    void stop() throws Exception { knowledge.close(); server.stop(0); }

    @Test
    void readsPassagesOfTheHelpCenterAndOfOneHotel() {
        assertThat(knowledge.help("tích điểm & đổi?", SECOND)).containsExactly(new Passage("help:a", Passage.Type.HELP, "A", "B", 0.7));
        assertThat(asked.get().getPath()).isEqualTo("/api/hotel/help-articles/passages");
        assertThat(asked.get().getQuery()).isEqualTo("q=tích+điểm+&+đổi?");
        knowledge.hotel(HOTEL, null, "bể bơi", SECOND);
        assertThat(asked.get().toString()).startsWith("/api/hotel/hotels/" + HOTEL + "/passages?q=").doesNotContain("roomTypeId");
        knowledge.hotel(HOTEL, HOTEL, "bể bơi", SECOND);
        assertThat(asked.get().toString()).endsWith("&roomTypeId=" + HOTEL);
        assertThatThrownBy(() -> knowledge.hotel("../x", null, "bể bơi", SECOND)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "x", "{\"passages\":[{\"source\":\"help:a\",\"type\":\"REVIEW\",\"content\":\"B\",\"score\":0.7}]}",
            "{\"passages\":[{\"source\":\"help:a\",\"type\":\"HELP\",\"content\":\"B\",\"score\":0.7}]}",
            "{\"passages\":[{\"source\":\"policy:a:0\",\"type\":\"POLICY\",\"content\":\"\",\"score\":0.7}]}",
            "{\"passages\":[{\"source\":\"policy:a:0\",\"type\":\"POLICY\",\"content\":\"B\"}]}"})
    void anUnexpectedAnswerIsUnavailable(String unexpected) {
        body = unexpected;
        assertThatThrownBy(() -> knowledge.help("tích điểm", SECOND)).isInstanceOf(KnowledgeSource.Unavailable.class);
    }

    @Test
    void anErrorOrALateAnswerIsUnavailable() {
        status = 503;
        assertThatThrownBy(() -> knowledge.help("tích điểm", SECOND)).isInstanceOf(KnowledgeSource.Unavailable.class);
        status = 200;
        delay = 600;
        assertThatThrownBy(() -> knowledge.help("tích điểm", Duration.ofMillis(150))).isInstanceOf(KnowledgeSource.Unavailable.class);
    }
}
