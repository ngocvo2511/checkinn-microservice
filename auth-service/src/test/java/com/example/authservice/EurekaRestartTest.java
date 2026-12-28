package com.example.authservice;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** A restarted Eureka has forgotten every service and answers heartbeats with 404 and Spring's error body. */
@SpringBootTest(properties = {
        "SECRET_KEY=synthetic-context-test-signing-secret-0123456789abcdef0123456789abcdef",
        "eureka.client.enabled=true",
        "grpc.server.port=-1",
        "eureka.client.fetch-registry=false",
        "eureka.client.initial-instance-info-replication-interval-seconds=0",
        "eureka.instance.lease-renewal-interval-in-seconds=1"
})
@DirtiesContext
class EurekaRestartTest {
    private static volatile CountDownLatch registration = new CountDownLatch(1);
    private static HttpServer eureka;

    @DynamicPropertySource
    static void eureka(DynamicPropertyRegistry registry) throws IOException {
        eureka = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        eureka.createContext("/eureka/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            if (exchange.getRequestMethod().equals("POST")) {
                registration.countDown();
                exchange.sendResponseHeaders(204, -1);
            } else {
                byte[] body = "{\"timestamp\":\"2026-12-27T16:47:58.556Z\",\"status\":404,\"error\":\"Not Found\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(404, body.length);
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        eureka.start();
        registry.add("eureka.client.service-url.defaultZone", () -> "http://127.0.0.1:" + eureka.getAddress().getPort() + "/eureka/");
    }

    @AfterAll
    static void stop() {
        eureka.stop(0);
    }

    @Test
    void registersAgain() throws InterruptedException {
        // The registrations made while the service started do not count.
        registration = new CountDownLatch(1);
        assertThat(registration.await(10, TimeUnit.SECONDS)).as("registered again after Eureka forgot the service").isTrue();
    }
}
