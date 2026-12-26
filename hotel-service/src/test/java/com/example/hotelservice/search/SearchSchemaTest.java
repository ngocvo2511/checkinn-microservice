package com.example.hotelservice.search;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class SearchSchemaTest {
    // Port 1 is never listening, so connections are refused at once.
    private static final String UNREACHABLE = "jdbc:postgresql://127.0.0.1:1/none";

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withBean(DataSourceProperties.class, SearchSchemaTest::unreachable)
            .withBean(JdbcTemplate.class, () -> new JdbcTemplate(new DriverManagerDataSource(UNREACHABLE, "app", "app")))
            .withUserConfiguration(SearchSchema.class);

    @Test
    void absentUnlessEnabled() {
        context.run(c -> assertThat(c).doesNotHaveBean(SearchSchema.class));
        context.withPropertyValues("hotel.text-search.enabled=false")
                .run(c -> assertThat(c).doesNotHaveBean(SearchSchema.class));
    }

    @Test
    void unreachableDatabaseDoesNotStopStartup() {
        context.withPropertyValues("hotel.text-search.enabled=true").run(c -> {
            var schema = c.getBean(SearchSchema.class);
            assertThatCode(() -> schema.run(null)).doesNotThrowAnyException();
            assertThat(schema.isReady()).isFalse();
        });
    }

    private static DataSourceProperties unreachable() {
        var properties = new DataSourceProperties();
        properties.setUrl(UNREACHABLE);
        properties.setUsername("app");
        properties.setPassword("app");
        return properties;
    }
}
