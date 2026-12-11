package com.example.orderservice.grpc;

import com.example.orderservice.security.OrderServiceTokenProvider;
import net.devh.boot.grpc.client.autoconfigure.GrpcClientAutoConfiguration;
import net.devh.boot.grpc.client.autoconfigure.GrpcDiscoveryClientAutoConfiguration;
import net.devh.boot.grpc.common.autoconfigure.GrpcCommonCodecAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.cloud.client.discovery.simple.SimpleDiscoveryClient;
import org.springframework.cloud.client.discovery.simple.SimpleDiscoveryProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;

class LegProviderClientConfigTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(LegProviderProperties.class)
    @Import(LegProviderClientConfig.class)
    static class Collaborators {
        @Bean
        DiscoveryClient discoveryClient() {
            return new SimpleDiscoveryClient(new SimpleDiscoveryProperties());
        }

        @Bean
        OrderServiceTokenProvider orderServiceTokenProvider() {
            return new OrderServiceTokenProvider("0123456789abcdef0123456789abcdef", Clock.systemUTC());
        }

        @Bean
        com.example.orderservice.resilience.CircuitBreakers circuitBreakers() {
            return com.example.orderservice.resilience.CircuitBreakers.disabled();
        }
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(GrpcCommonCodecAutoConfiguration.class,
                    GrpcClientAutoConfiguration.class, GrpcDiscoveryClientAutoConfiguration.class))
            .withUserConfiguration(Collaborators.class)
            .withPropertyValues(
                    "grpc.client.booking-service.address=discovery:///booking-service",
                    "grpc.client.transport-service.address=discovery:///transport-service",
                    "grpc.client.tour-service.address=discovery:///tour-service");

    @Test
    void createsDiscoveryChannelsAtStartup() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(LegProviderClients.class);
        });
    }
}
