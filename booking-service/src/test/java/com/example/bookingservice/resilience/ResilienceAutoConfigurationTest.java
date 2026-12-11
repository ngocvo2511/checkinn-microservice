package com.example.bookingservice.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.net.URL;
import java.util.Collections;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.autoconfigure.metrics.CompositeMeterRegistryAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.metrics.MetricsAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.metrics.export.simple.SimpleMetricsExportAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.annotation.ImportCandidates;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Loads the real Resilience4j auto-configuration, which slice tests leave out. */
class ResilienceAutoConfigurationTest {

    private static Class<?>[] resilience4jAutoConfigurations() {
        ClassLoader loader = ResilienceAutoConfigurationTest.class.getClassLoader();
        return Stream.concat(
                        ImportCandidates.load(AutoConfiguration.class, loader).getCandidates().stream()
                                .filter(name -> name.startsWith("io.github.resilience4j.")),
                        Stream.of(MetricsAutoConfiguration.class.getName(), CompositeMeterRegistryAutoConfiguration.class.getName(),
                                SimpleMetricsExportAutoConfiguration.class.getName()))
                .map(name -> {
                    try {
                        return Class.forName(name, false, loader);
                    } catch (ClassNotFoundException e) {
                        throw new IllegalStateException(e);
                    }
                })
                .toArray(Class<?>[]::new);
    }

    @Test
    void applicationYamlCreatesEveryBreakerThroughTheRealAutoConfiguration() {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(resilience4jAutoConfigurations()))
                .withUserConfiguration(CircuitBreakers.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(CircuitBreakers.class);
                    assertThat(context.getBean(CircuitBreakerRegistry.class).getAllCircuitBreakers())
                            .extracting(CircuitBreaker::getName)
                            .contains("hotel-catalog", "hotel-inventory", "user-loyalty", "hold-admission-store");
                });
    }

    /** The Spring Cloud BOM pins some modules to an older line; mixed versions fail only when the full application starts. */
    @Test
    void everyResilience4jModuleOnTheClasspathHasTheSameVersion() throws Exception {
        Pattern module = Pattern.compile("/io/github/resilience4j/(resilience4j-[a-z0-9-]+)/([^/]+)/");
        var versions = new java.util.TreeMap<String, String>();
        for (URL manifest : Collections.list(getClass().getClassLoader().getResources("META-INF/MANIFEST.MF"))) {
            Matcher matcher = module.matcher(manifest.toString());
            if (matcher.find()) versions.put(matcher.group(1), matcher.group(2));
        }
        assertThat(versions).containsKeys("resilience4j-spring6", "resilience4j-circuitbreaker", "resilience4j-micrometer");
        assertThat(versions.values().stream().distinct()).as(versions.toString()).hasSize(1);
    }
}
