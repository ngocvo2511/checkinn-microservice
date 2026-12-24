package com.example.aiagent.itinerary;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PlannerIsolationTest {

    @Test
    void plannerDependsOnNoOtherPackageOfTheService() throws IOException {
        try (var files = Files.walk(Path.of("src/main/java/com/example/aiagent/itinerary"))) {
            List<Path> sources = files.filter(f -> f.toString().endsWith(".java")).toList();
            assertThat(sources).hasSizeGreaterThan(10);
            for (Path source : sources) {
                assertThat(Files.readAllLines(source)).as(source.toString())
                        .noneMatch(line -> line.contains("com.example.aiagent.") && !line.contains("com.example.aiagent.itinerary"));
            }
        }
    }
}
