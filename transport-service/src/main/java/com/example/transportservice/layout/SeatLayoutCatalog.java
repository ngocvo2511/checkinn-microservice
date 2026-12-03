package com.example.transportservice.layout;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/** Fixed, versioned layouts shipped with the service; operators pick one but cannot edit it. */
@Component
public class SeatLayoutCatalog {

    private final Map<String, SeatLayout> layouts = new TreeMap<>();

    public SeatLayoutCatalog(ObjectMapper json) throws IOException {
        for (Resource resource : new PathMatchingResourcePatternResolver().getResources("classpath:layouts/*.json")) {
            try (InputStream in = resource.getInputStream()) {
                SeatLayout layout = json.readValue(in, SeatLayout.class);
                if (layouts.putIfAbsent(layout.code(), layout) != null) throw new IllegalStateException("Duplicate layout " + layout.code());
            }
        }
        if (layouts.isEmpty()) throw new IllegalStateException("No seat layouts found");
    }

    public Optional<SeatLayout> find(String code) {
        return Optional.ofNullable(code == null ? null : layouts.get(code));
    }

    public SeatLayout require(String code) {
        return find(code).orElseThrow(() -> new IllegalStateException("Unknown layout " + code));
    }

    public Collection<SeatLayout> all() {
        return layouts.values();
    }
}
