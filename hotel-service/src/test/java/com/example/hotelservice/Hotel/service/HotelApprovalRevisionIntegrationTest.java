package com.example.hotelservice.Hotel.service;

import com.example.hotelservice.Hotel.enums.LegalChangeStatus;
import com.example.hotelservice.Hotel.mapper.HotelMapper;
import com.example.hotelservice.Hotel.repository.*;
import com.example.hotelservice.Policy.dto.request.PolicyRequest;
import com.example.hotelservice.Policy.repository.*;
import com.example.hotelservice.Question.repository.QuestionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.*;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Real PostgreSQL: the forced revision bump, stale approve/reject and the one-open-request index. */
@EnabledIfEnvironmentVariable(named = "CHECKINN_RANGE_TEST", matches = "true")
class HotelApprovalRevisionIntegrationTest {
    @org.springframework.boot.test.context.TestConfiguration
    @EnableTransactionManagement(proxyTargetClass = true)
    @EnableJpaRepositories(basePackageClasses = {HotelRepository.class, QuestionRepository.class, HotelPolicyRepository.class})
    static class Config {
        @Bean DriverManagerDataSource dataSource() {
            String url = System.getenv("CHECKINN_RANGE_DB_URL");
            assertThat(url).startsWith("jdbc:postgresql://127.0.0.1:").endsWith("/checkinn_hotel");
            return new DriverManagerDataSource(url, "checkinn_test", System.getenv("CHECKINN_RANGE_DB_PASSWORD"));
        }
        @Bean LocalContainerEntityManagerFactoryBean entityManagerFactory(DriverManagerDataSource source) {
            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(source);
            factory.setPackagesToScan("com.example.hotelservice");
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
        @Bean AccommodationTypeService accommodationTypes(HotelRepository hotels) {
            return new AccommodationTypeService(hotels, mock(AccommodationTypeChangeRepository.class));
        }
        @Bean HotelRevision revision(AccommodationTypeService types, jakarta.persistence.EntityManagerFactory emf) {
            return new HotelRevision(types, SharedEntityManagerCreator.createSharedEntityManager(emf));
        }
        @Bean HotelServiceImpl service(AccommodationTypeService types, HotelRevision revision, HotelRepository hotels,
                                       HotelPolicyRepository policies, PolicyCategoryTypeRepository categories, QuestionRepository questions) {
            return new HotelServiceImpl(types, mock(UserGrpcClient.class), mock(com.example.hotelservice.MediaAsset.service.MediaClient.class),
                    hotels, policies, categories, questions,
                    mock(com.example.hotelservice.Amenity.repository.HotelAmenityCategoryRepository.class),
                    mock(com.example.hotelservice.Amenity.repository.HotelAmenityRepository.class),
                    mock(com.example.hotelservice.City.repository.CityRepository.class), new com.fasterxml.jackson.databind.ObjectMapper(),
                    mock(HotelMapper.class), mock(com.example.hotelservice.MediaAsset.repository.MediaAssetRepository.class), revision);
        }
        @Bean HotelLegalChangeService legalChanges(HotelRepository hotels, HotelLegalChangeRequestRepository requests,
                                                   AccommodationTypeService types, PlatformTransactionManager tx,
                                                   jakarta.persistence.EntityManagerFactory emf) {
            return new HotelLegalChangeService(hotels, requests, types, mock(com.example.hotelservice.MediaAsset.service.MediaClient.class), tx,
                    SharedEntityManagerCreator.createSharedEntityManager(emf));
        }
    }

    static class Fixture implements AutoCloseable {
        final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(Config.class);
        final JdbcTemplate db = context.getBean(JdbcTemplate.class);
        final HotelServiceImpl service = context.getBean(HotelServiceImpl.class);
        final HotelRevision revision = context.getBean(HotelRevision.class);
        final HotelLegalChangeService legalChanges = context.getBean(HotelLegalChangeService.class);
        final TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        final UUID hotel = UUID.randomUUID(), owner = UUID.randomUUID(), admin = UUID.randomUUID(), category = UUID.randomUUID();
        final String categoryName = "Synthetic approval " + category;

        Fixture(String status) {
            assertThat(db.queryForMap("SELECT current_database() db,current_user usr")).containsEntry("db", "checkinn_hotel").containsEntry("usr", "checkinn_test");
            assertThat(db.update("INSERT INTO hotels(id,owner_id,city_id,name,address,approved_status,is_active,business_license_number,tax_id,created_at,updated_at,accommodation_type,revision) "
                    + "SELECT ?,?,h.city_id,'Synthetic approval hotel','{\"street\":\"Synthetic\",\"city\":\"Synthetic\",\"country\":\"VN\"}'::jsonb,?,?,'SYNTHETIC-BL','SYNTHETIC-TAX',now(),now(),'HOTEL',0 FROM hotels h LIMIT 1",
                    hotel, owner, status, "APPROVED".equals(status))).isEqualTo(1);
            db.update("INSERT INTO policy_category_types(id,name) VALUES (?,?)", category, categoryName);
        }
        long revisionInDb() { return db.queryForObject("SELECT revision FROM hotels WHERE id=?", Long.class, hotel); }
        String column(String name) { return db.queryForObject("SELECT " + name + " FROM hotels WHERE id=?", String.class, hotel); }
        PolicyRequest policy(String text) { var p = new PolicyRequest(); p.setCategory(categoryName); p.setContent(text); return p; }
        @Override public void close() {
            try {
                db.update("DELETE FROM hotel_legal_change_requests WHERE hotel_id=?", hotel);
                db.update("DELETE FROM hotel_policies WHERE hotel_id=?", hotel);
                db.update("DELETE FROM hotels WHERE id=? AND owner_id=?", hotel, owner);
                db.update("DELETE FROM policy_category_types WHERE id=?", category);
            } finally { context.close(); }
        }
    }

    @Test
    void touchIncrementsTheStoredRevisionOncePerTransaction() {
        try (var f = new Fixture("PENDING")) {
            long start = f.revisionInDb();
            f.tx.executeWithoutResult(s -> f.revision.touch(f.hotel));
            assertThat(f.revisionInDb()).isEqualTo(start + 1);
            f.tx.executeWithoutResult(s -> f.revision.touch(f.hotel));
            assertThat(f.revisionInDb()).isEqualTo(start + 2);
            f.tx.executeWithoutResult(s -> { f.revision.touch(f.hotel); f.revision.touch(f.hotel); });
            assertThat(f.revisionInDb()).isEqualTo(start + 3);
        }
    }

    @Test
    void touchOutsideATransactionIsRefused() {
        try (var f = new Fixture("PENDING")) {
            assertThatThrownBy(() -> f.revision.touch(f.hotel)).isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
        }
    }

    @Test
    void policyEditDuringReviewMakesTheLoadedApprovalStale() {
        try (var f = new Fixture("PENDING")) {
            long loaded = f.revisionInDb();
            f.service.addPolicy(f.hotel, f.policy("Synthetic cancellation"), f.owner);
            assertThat(f.revisionInDb()).isGreaterThan(loaded);
            assertThatThrownBy(() -> f.service.approveHotel(f.hotel, loaded)).isInstanceOf(ResponseStatusException.class);
            assertThat(f.column("approved_status")).isEqualTo("PENDING");
            f.service.approveHotel(f.hotel, f.revisionInDb());
            assertThat(f.column("approved_status")).isEqualTo("APPROVED");
        }
    }

    @Test
    void rejectingAnApprovedHotelKeepsItLive() {
        try (var f = new Fixture("APPROVED")) {
            assertThatThrownBy(() -> f.service.rejectHotel(f.hotel, f.revisionInDb(), "Synthetic note")).isInstanceOf(ResponseStatusException.class);
            assertThat(f.column("approved_status")).isEqualTo("APPROVED");
            assertThat(f.db.queryForObject("SELECT is_active FROM hotels WHERE id=?", Boolean.class, f.hotel)).isTrue();
        }
    }

    @Test
    void legalChangeKeepsApprovedValuesUntilAnAdminApproves() {
        try (var f = new Fixture("APPROVED")) {
            var first = f.legalChanges.propose(f.hotel, f.owner, new HotelLegalChangeService.Fields(null, "SYNTHETIC-TAX-1", null, null), null);
            var second = f.legalChanges.propose(f.hotel, f.owner, new HotelLegalChangeService.Fields(null, "SYNTHETIC-TAX-2", null, null), null);
            assertThat(f.db.queryForObject("SELECT status FROM hotel_legal_change_requests WHERE id=?", String.class, first.id())).isEqualTo("SUPERSEDED");
            assertThat(f.column("tax_id")).isEqualTo("SYNTHETIC-TAX");
            assertThatThrownBy(() -> f.db.update("INSERT INTO hotel_legal_change_requests(id,hotel_id,owner_id,status,base_revision,created_at) VALUES (?,?,?,'PENDING',0,now())",
                    UUID.randomUUID(), f.hotel, f.owner)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            var decided = f.legalChanges.approve(second.id(), f.admin, true);
            assertThat(decided.status()).isEqualTo(LegalChangeStatus.APPROVED);
            assertThat(f.column("tax_id")).isEqualTo("SYNTHETIC-TAX-2");
            assertThat(f.column("approved_status")).isEqualTo("APPROVED");
        }
    }
}
