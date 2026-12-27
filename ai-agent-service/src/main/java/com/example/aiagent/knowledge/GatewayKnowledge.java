package com.example.aiagent.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.util.Timeout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Reads passages of hotel-service through the trusted Gateway origin: no credentials, cookies, proxy, redirects or retries. */
public final class GatewayKnowledge implements KnowledgeSource, AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(GatewayKnowledge.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_BODY_BYTES = 64 * 1024;
    private static final int MAX_PASSAGES = 4;

    private final URI origin;
    private final CloseableHttpClient client;

    public GatewayKnowledge(URI origin, Duration connectTimeout) {
        if (origin == null || !Set.of("http", "https").contains(origin.getScheme()) || origin.getHost() == null
                || origin.getRawUserInfo() != null || origin.getRawQuery() != null || origin.getRawFragment() != null
                || !(origin.getRawPath().isEmpty() || origin.getRawPath().equals("/"))) {
            throw new IllegalArgumentException("Invalid trusted Gateway origin");
        }
        this.origin = origin;
        var pool = PoolingHttpClientConnectionManagerBuilder.create().setMaxConnTotal(8).setMaxConnPerRoute(8)
                .setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(Timeout.of(connectTimeout)).build()).build();
        this.client = HttpClients.custom().setConnectionManager(pool).disableAutomaticRetries().disableRedirectHandling()
                .disableCookieManagement().disableAuthCaching().disableContentCompression().build();
    }

    @Override
    public List<Passage> help(String question, Duration timeout) {
        return read("/api/hotel/help-articles/passages?q=" + encoded(question), timeout);
    }

    @Override
    public List<Passage> hotel(String hotelId, String roomTypeId, String question, Duration timeout) {
        return read("/api/hotel/hotels/" + UUID.fromString(hotelId) + "/passages?q=" + encoded(question)
                + (roomTypeId == null ? "" : "&roomTypeId=" + UUID.fromString(roomTypeId)), timeout);
    }

    private static String encoded(String text) { return URLEncoder.encode(text, StandardCharsets.UTF_8); }

    private List<Passage> read(String path, Duration timeout) {
        var request = new HttpGet(origin.resolve(path));
        var limit = Timeout.of(timeout);
        request.setConfig(RequestConfig.custom().setRedirectsEnabled(false).setAuthenticationEnabled(false)
                .setConnectionRequestTimeout(limit).setResponseTimeout(limit).build());
        request.setHeader("Accept", "application/json");
        request.setHeader("Accept-Encoding", "identity");
        request.setHeader("X-Request-ID", UUID.randomUUID().toString());
        try {
            return client.execute(request, response -> {
                var entity = response.getEntity();
                if (response.getCode() != 200 || entity == null) {
                    request.cancel();
                    throw unavailable("STATUS_" + response.getCode());
                }
                byte[] body = entity.getContent().readNBytes(MAX_BODY_BYTES + 1);
                if (body.length > MAX_BODY_BYTES) {
                    request.cancel();
                    throw unavailable("TOO_LARGE");
                }
                return passages(JSON.readTree(body).path("passages"));
            });
        } catch (IOException failure) {
            throw unavailable(failure.getClass().getSimpleName());
        }
    }

    static List<Passage> passages(JsonNode list) {
        if (!list.isArray() || list.size() > MAX_PASSAGES) throw unavailable("INVALID_RESPONSE");
        var found = new ArrayList<Passage>();
        for (JsonNode node : list) {
            Passage passage;
            try {
                passage = new Passage(node.path("source").textValue(), Passage.Type.valueOf(node.path("type").asText()), node.path("title").textValue(),
                        node.path("content").textValue(), node.path("score").isNumber() ? node.path("score").doubleValue() : -1);
            } catch (IllegalArgumentException unknownType) { throw unavailable("INVALID_RESPONSE"); }
            if (!passage.wellFormed()) throw unavailable("INVALID_RESPONSE");
            found.add(passage);
        }
        return List.copyOf(found);
    }

    /** The path is left out: it holds the question. */
    private static Unavailable unavailable(String reason) {
        log.warn("agent_passages outcome=UNAVAILABLE reason={}", reason);
        return new Unavailable();
    }

    @Override
    public void close() throws IOException { client.close(); }
}
