package com.example.orderservice.schema;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.type.filter.AnnotationTypeFilter;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Docker-free guard that every mapped entity column exists in the Flyway migrations and every table has an entity.
 * OrderSchemaValidationTest runs the real Hibernate validation against PostgreSQL.
 */
class EntitySchemaMappingTest {

    private static final Pattern CREATE_TABLE = Pattern.compile("CREATE TABLE (\\w+) \\((.*?)\\n\\);", Pattern.DOTALL);
    private static final Pattern ADD_COLUMN = Pattern.compile("ALTER TABLE (\\w+) ADD COLUMN (\\w+)");
    private static final Map<String, Set<String>> TABLES = new LinkedHashMap<>();
    private static final List<Class<?>> ENTITIES = new ArrayList<>();

    @BeforeAll
    static void load() throws Exception {
        try (InputStream in = EntitySchemaMappingTest.class.getResourceAsStream("/db/migration/V1__order_schema.sql")) {
            String sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            Matcher table = CREATE_TABLE.matcher(sql);
            while (table.find()) {
                Set<String> columns = new LinkedHashSet<>();
                for (String line : table.group(2).split("\\n")) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty() || trimmed.startsWith("CONSTRAINT") || trimmed.startsWith("--")
                            || !Character.isLetter(trimmed.charAt(0)) || trimmed.startsWith("OR ") || trimmed.startsWith("AND ")) continue;
                    columns.add(trimmed.split("\\s+")[0]);
                }
                TABLES.put(table.group(1), columns);
            }
        }
        Resource[] later = new PathMatchingResourcePatternResolver().getResources("classpath:db/migration/V*.sql");
        for (Resource migration : later) {
            try (InputStream in = migration.getInputStream()) {
                Matcher added = ADD_COLUMN.matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                while (added.find()) TABLES.get(added.group(1)).add(added.group(2));
            }
        }
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
        for (var candidate : scanner.findCandidateComponents("com.example.orderservice")) {
            ENTITIES.add(Class.forName(candidate.getBeanClassName()));
        }
    }

    private static List<Field> persistentFields(Class<?> type) {
        List<Field> fields = new ArrayList<>();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || Modifier.isTransient(field.getModifiers())
                        || field.isAnnotationPresent(Transient.class)) continue;
                fields.add(field);
            }
        }
        return fields;
    }

    @Test
    void migrationDeclaresTheSagaTables() {
        assertThat(TABLES.keySet()).contains("trips", "trip_days", "trip_items", "orders", "order_legs", "order_transitions",
                "allocations", "order_payments", "refunds", "manual_refund_requests", "saga_outbox", "processed_events",
                "order_event_outbox", "order_loyalty_commands");
    }

    @Test
    void everyEntityColumnExistsInItsTable() {
        assertThat(ENTITIES).hasSize(TABLES.size());
        for (Class<?> entity : ENTITIES) {
            String table = entity.getAnnotation(Table.class).name();
            assertThat(TABLES).as(entity.getSimpleName()).containsKey(table);
            Set<String> mapped = new LinkedHashSet<>();
            for (Field field : persistentFields(entity)) {
                Column column = field.getAnnotation(Column.class);
                assertThat(column).as(entity.getSimpleName() + "." + field.getName() + " needs an explicit @Column").isNotNull();
                mapped.add(column.name());
            }
            assertThat(TABLES.get(table)).as(table).containsExactlyInAnyOrderElementsOf(mapped);
        }
    }
}
