package com.example.hotelservice.search;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.Collections;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Runs against the two throwaway servers started by docker/text-search-schema-test.py. */
@EnabledIfEnvironmentVariable(named = "TEXT_SEARCH_SCHEMA_TEST", matches = "true")
class SearchSchemaPostgresTest {
    private static final String ADMIN = "postgres";
    private static final String OWNER = "text_search_owner";
    private static final String APP = "checkinn_hotel_app";
    private static final String VECTOR = "[" + String.join(",", Collections.nCopies(384, "0.1")) + "]";

    private final String vectorServer = System.getenv("TEXT_SEARCH_VECTOR_SERVER");
    private final String plainServer = System.getenv("TEXT_SEARCH_PLAIN_SERVER");

    @Test
    void createsSchemaOnceInNewDatabase() {
        String url = newDatabase(vectorServer, ADMIN);
        assertThat(schema(url, ADMIN, "").prepare()).isTrue();
        assertThat(schema(url, ADMIN, "").prepare()).isTrue();

        var jdbc = jdbc(url, ADMIN);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM search.flyway_schema_history WHERE version = '1' AND success", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT to_regclass('public.flyway_schema_history') IS NULL", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("SELECT revision FROM search.index_state", Long.class)).isZero();
    }

    @Test
    void databaseWithoutVectorSupportStaysNotReady() {
        String url = newDatabase(plainServer, ADMIN);
        var schema = schema(url, ADMIN, "");
        schema.run(null);
        assertThat(schema.isReady()).isFalse();
        assertThat(jdbc(url, ADMIN).queryForObject("SELECT to_regclass('search.chunks') IS NULL", Boolean.class)).isTrue();
    }

    @Test
    void separateOwnerAndApplicationRoles() {
        String url = newDatabase(vectorServer, OWNER);
        installVectorAsAdmin(url, true);
        assertThat(schema(url, APP, OWNER).prepare()).isTrue();

        var app = jdbc(url, APP);
        app.update("""
                INSERT INTO search.chunks (hotel_id, source_type, source_id, position, content, content_hash, model_version, embedding)
                VALUES (?, 'HOTEL', ?, 0, 'ban công', ?, 'm1', ?::extensions.vector)
                """, UUID.randomUUID(), UUID.randomUUID(), "0".repeat(64), VECTOR);
        assertThat(app.queryForObject("SELECT embedding OPERATOR(extensions.<=>) ?::extensions.vector FROM search.chunks",
                Double.class, VECTOR)).isLessThan(1e-6);
        app.update("INSERT INTO search.index_runs (kind, status) VALUES ('REFRESH', 'RUNNING')");
        assertThat(app.update("UPDATE search.index_state SET revision = revision + 1 WHERE id = 1")).isEqualTo(1);
        assertThatThrownBy(() -> app.execute("ALTER TABLE search.chunks ADD COLUMN forbidden integer"))
                .rootCause().hasMessageContaining("must be owner");
        assertThatThrownBy(() -> app.update("INSERT INTO search.index_state (id) VALUES (1)"))
                .rootCause().hasMessageContaining("permission denied");
    }

    @Test
    void applicationRoleWithoutAccessToTheExtensionIsNotReady() {
        String url = newDatabase(vectorServer, OWNER);
        installVectorAsAdmin(url, false);
        assertThat(schema(url, APP, OWNER).prepare()).isFalse();
        jdbc(url, ADMIN).execute("GRANT USAGE ON SCHEMA extensions TO " + APP);
        assertThat(schema(url, APP, OWNER).prepare()).isTrue();
    }

    @Test
    void rejectsInconsistentRows() {
        String url = newDatabase(vectorServer, ADMIN);
        assertThat(schema(url, ADMIN, "").prepare()).isTrue();
        var jdbc = jdbc(url, ADMIN);
        String insert = "INSERT INTO search.chunks (hotel_id, source_type, source_id, position, content, content_hash, model_version) VALUES (?, ?, ?, 0, 'x', 'x', ?)";
        assertThat(jdbc.update(insert, UUID.randomUUID(), "ROOM", UUID.randomUUID(), null)).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID(), "ROOM", UUID.randomUUID(), "m1")).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update(insert, UUID.randomUUID(), "OTHER", UUID.randomUUID(), null)).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("INSERT INTO search.index_state (id) VALUES (2)")).isInstanceOf(DataAccessException.class);
    }

    private static void installVectorAsAdmin(String url, boolean applicationMayUseIt) {
        var admin = jdbc(url, ADMIN);
        admin.execute("CREATE SCHEMA extensions");
        admin.execute("CREATE EXTENSION vector WITH SCHEMA extensions");
        admin.execute("GRANT USAGE ON SCHEMA extensions TO " + OWNER + (applicationMayUseIt ? "," + APP : ""));
    }

    private static String newDatabase(String server, String owner) {
        String name = "text_search_" + UUID.randomUUID().toString().replace("-", "");
        jdbc(server + "/postgres", ADMIN).execute("CREATE DATABASE " + name + " OWNER " + owner);
        // Same URL shape as the canonical profile.
        return server + "/" + name + "?currentSchema=public";
    }

    private static SearchSchema schema(String url, String applicationUser, String migrationUser) {
        var properties = new DataSourceProperties();
        properties.setUrl(url);
        properties.setUsername(applicationUser);
        properties.setPassword("");
        return new SearchSchema(properties, jdbc(url, applicationUser), migrationUser, "");
    }

    private static JdbcTemplate jdbc(String url, String user) {
        return new JdbcTemplate(new DriverManagerDataSource(url, user, ""));
    }
}
