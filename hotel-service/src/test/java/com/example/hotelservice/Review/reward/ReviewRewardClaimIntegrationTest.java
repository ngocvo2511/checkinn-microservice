package com.example.hotelservice.Review.reward;

import com.example.hotelservice.Hotel.service.UserGrpcClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** Needs the PostgreSQL test database, like the other CHECKINN_RANGE_TEST integration tests. */
@EnabledIfEnvironmentVariable(named = "CHECKINN_RANGE_TEST", matches = "true")
class ReviewRewardClaimIntegrationTest {

    @org.springframework.boot.test.context.TestConfiguration
    @EnableTransactionManagement(proxyTargetClass = true)
    @EnableJpaRepositories(basePackageClasses = ReviewRewardTaskRepository.class)
    static class Config {
        @Bean DriverManagerDataSource dataSource() {
            String url = System.getenv("CHECKINN_RANGE_DB_URL");
            assertThat(url).startsWith("jdbc:postgresql://127.0.0.1:").endsWith("/checkinn_hotel");
            return new DriverManagerDataSource(url, "checkinn_test", System.getenv("CHECKINN_RANGE_DB_PASSWORD"));
        }
        @Bean LocalContainerEntityManagerFactoryBean entityManagerFactory(DriverManagerDataSource source) {
            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(source);
            factory.setPackagesToScan("com.example.hotelservice.Review.reward");
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "none",
                    "hibernate.physical_naming_strategy", "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
            return factory;
        }
        @Bean JpaTransactionManager transactionManager(jakarta.persistence.EntityManagerFactory factory, DriverManagerDataSource source) {
            var tx = new JpaTransactionManager(factory);
            tx.setDataSource(source);
            return tx;
        }
        @Bean JdbcTemplate jdbc(DriverManagerDataSource source) { return new JdbcTemplate(source); }
    }

    private ReviewRewardWorker worker(AnnotationConfigApplicationContext context, Clock clock) {
        var repo = context.getBean(ReviewRewardTaskRepository.class);
        return new ReviewRewardWorker(repo, mock(UserGrpcClient.class), new ReviewRewardMetrics(new SimpleMeterRegistry(), repo),
                context.getBean(JpaTransactionManager.class), clock, 5, Duration.ofMinutes(2), Duration.ofSeconds(30));
    }

    @Test
    void concurrentInstancesNeverClaimTheSameTaskAndExpiredLeasesBecomeDueAgain() throws Exception {
        try (var context = new AnnotationConfigApplicationContext(Config.class)) {
            var db = context.getBean(JdbcTemplate.class);
            db.execute(new String(getClass().getResourceAsStream("/db/migration/V7__Review_Reward_Tasks.sql").readAllBytes(), StandardCharsets.UTF_8));
            Instant now = Instant.now();
            Set<UUID> ids = new java.util.HashSet<>();
            for (int i = 0; i < 12; i++) {
                UUID id = UUID.randomUUID();
                ids.add(id);
                db.update("INSERT INTO review_reward_tasks(id,kind,review_id,booking_id,guest_id,status,attempts,next_attempt_at,created_at,updated_at) VALUES (?,'GRANT',?,?,?,'PENDING',0,?,?,?)",
                        id, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), java.sql.Timestamp.from(now.minusSeconds(10)),
                        java.sql.Timestamp.from(now), java.sql.Timestamp.from(now));
            }
            try {
                Clock clock = Clock.fixed(now, java.time.ZoneOffset.UTC);
                var first = worker(context, clock);
                var second = worker(context, clock);
                var start = new CountDownLatch(1);
                var pool = Executors.newFixedThreadPool(2);
                List<Future<List<ReviewRewardTask>>> claims = new ArrayList<>();
                for (var instance : List.of(first, second)) {
                    claims.add(pool.submit(() -> { start.await(); return instance.claim(); }));
                }
                start.countDown();
                List<UUID> claimed = new ArrayList<>();
                for (var claim : claims) claim.get().forEach(task -> claimed.add(task.getId()));
                pool.shutdown();

                var mine = claimed.stream().filter(ids::contains).collect(Collectors.toList());
                assertThat(mine).doesNotHaveDuplicates();
                assertThat(worker(context, clock).claim().stream().map(ReviewRewardTask::getId).filter(ids::contains)).isEmpty();

                Clock afterLease = Clock.fixed(now.plus(Duration.ofMinutes(3)), java.time.ZoneOffset.UTC);
                var recovered = worker(context, afterLease).claim().stream().map(ReviewRewardTask::getId).filter(ids::contains).toList();
                assertThat(recovered).isNotEmpty();
            } finally {
                ids.forEach(id -> db.update("DELETE FROM review_reward_tasks WHERE id=?", id));
            }
        }
    }
}
