package com.example.hotelservice.search;

import lombok.extern.slf4j.Slf4j;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Owns the {@code search} schema. Any failure leaves text search not ready and never stops the service, because
 * bookings and normal search do not depend on it.
 */
@Slf4j
@Component
@ConditionalOnProperty("hotel.text-search.enabled")
public class SearchSchema implements ApplicationRunner {
    static final String SCHEMA = "search";

    private final DataSourceProperties application;
    private final JdbcTemplate jdbc;
    private final String migrationUser;
    private final String migrationPassword;
    private volatile String vectorSchema;
    private boolean failureLogged;

    public SearchSchema(DataSourceProperties application, JdbcTemplate jdbc,
                        @Value("${spring.flyway.user:}") String migrationUser,
                        @Value("${spring.flyway.password:}") String migrationPassword) {
        this.application = application;
        this.jdbc = jdbc;
        this.migrationUser = migrationUser;
        this.migrationPassword = migrationPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        prepare();
    }

    public boolean isReady() {
        return vectorSchema != null;
    }

    /** Quoted schema of the vector extension, which differs between databases and is not always on the search path. */
    public String vectorSchema() {
        if (vectorSchema == null) throw new TextSearchUnavailableException(TextSearchUnavailableException.Reason.SEARCH_NOT_READY);
        return vectorSchema;
    }

    /** Safe to repeat: a database that was unreachable at startup can become ready later. */
    public synchronized boolean prepare() {
        if (isReady()) return true;
        try {
            migrate();
            vectorSchema = readVectorSchema();
            log.info("[TEXT_SEARCH_SCHEMA_READY]");
        } catch (RuntimeException e) {
            // The index job retries every few minutes; one stack trace is enough.
            if (!failureLogged) log.error("[TEXT_SEARCH_SCHEMA_FAILED] Text search stays not ready; other features are unaffected", e);
            else log.warn("[TEXT_SEARCH_SCHEMA_FAILED] Still not ready, type={}", e.getClass().getSimpleName());
            failureLogged = true;
        }
        return isReady();
    }

    private void migrate() {
        boolean separateOwner = StringUtils.hasText(migrationUser);
        Flyway.configure()
                .dataSource(application.determineUrl(),
                        separateOwner ? migrationUser : application.determineUsername(),
                        separateOwner ? migrationPassword : application.determinePassword())
                .locations("classpath:db/search")
                .schemas(SCHEMA)
                .defaultSchema(SCHEMA)
                .baselineOnMigrate(false)
                .cleanDisabled(true)
                .outOfOrder(false)
                .validateOnMigrate(true)
                .load()
                .migrate();
    }

    private String readVectorSchema() {
        jdbc.queryForObject("SELECT revision FROM search.index_state WHERE id = 1", Long.class);
        var usable = jdbc.queryForList("""
                SELECT quote_ident(n.nspname) FROM pg_extension e JOIN pg_namespace n ON n.oid = e.extnamespace
                WHERE e.extname = 'vector' AND has_schema_privilege(current_user, n.oid, 'USAGE')
                """, String.class);
        if (usable.isEmpty()) {
            throw new IllegalStateException("The application role needs USAGE on the schema of the vector extension");
        }
        return usable.get(0);
    }
}
