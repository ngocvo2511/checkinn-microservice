package com.example.aiagent.itinerary;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/** A frozen planning input: everything one run needs, so experiments use neither network nor database. */
public record ItineraryInstance(String name, Purpose purpose, String city, int requestedSights, List<Day> days, Pace pace, Set<Theme> interests,
                                List<PlanningPlace> sights, List<PlanningPlace> dining, TravelMatrix matrix) {

    public enum Purpose { TUNING, COMPARISON, EXACT, CONFIRMATION }

    /** ISO date and minutes after midnight. */
    public record Day(String date, int start, int end) {
    }

    static final String CHECKSUMS = "SHA256SUMS";
    static final ObjectMapper JSON = new ObjectMapper().addMixIn(PlanningPlace.class, PlaceFields.class);

    /** Without field access, Jackson would also write {@code isDining()} as a property. */
    @com.fasterxml.jackson.annotation.JsonAutoDetect(isGetterVisibility = com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility.NONE)
    @JsonDeserialize
    private interface PlaceFields {
    }

    PlanningProblem problem(PlannerWeights weights) {
        var planned = days.stream().map(d -> new PlanningProblem.Day(java.time.LocalDate.parse(d.date()), d.start(), d.end())).toList();
        return ItineraryService.problem(planned, sights, dining, matrix, pace, true, interests, Set.of(), weights);
    }

    static void freeze(Path directory, List<ItineraryInstance> instances) throws IOException {
        Files.createDirectories(directory);
        var sums = new StringBuilder();
        for (var instance : instances) {
            byte[] content = JSON.writeValueAsBytes(instance);
            Files.write(directory.resolve(instance.name() + ".json"), content);
            sums.append(sha256(content)).append("  ").append(instance.name()).append(".json\n");
        }
        Files.writeString(directory.resolve(CHECKSUMS), sums);
    }

    /** Fails on any file that is missing, changed or not listed. */
    static List<ItineraryInstance> load(Path directory) throws IOException {
        var instances = new ArrayList<ItineraryInstance>();
        var listed = new HashSet<String>();
        for (String line : Files.readAllLines(directory.resolve(CHECKSUMS))) {
            String[] entry = line.split(" {2}", 2);
            if (entry.length != 2 || !entry[1].matches("[a-z0-9-]+\\.json") || !listed.add(entry[1])) throw new IOException("Invalid checksum line: " + line);
            Path file = directory.resolve(entry[1]);
            byte[] content = Files.readAllBytes(file);
            if (!sha256(content).equals(entry[0])) throw new IOException("Checksum mismatch: " + file);
            instances.add(JSON.readValue(content, ItineraryInstance.class));
        }
        try (var files = Files.list(directory)) {
            for (Path file : files.toList()) {
                String name = file.getFileName().toString();
                if (name.endsWith(".json") && !listed.contains(name)) throw new IOException("Not in " + CHECKSUMS + ": " + file);
            }
        }
        return instances;
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
