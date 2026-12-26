package com.example.hotelservice.search;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.util.UUID;

/** A new database on the throwaway server of docker/text-search-schema-test.py, with the hotel columns the index reads. */
class SearchDatabase {
    final DataSource dataSource;
    final JdbcTemplate jdbc;
    private final JdbcTemplate tables;
    final SearchSchema schema;

    SearchDatabase() {
        this("postgres", "postgres");
    }

    /**
     * Laid out like the hosted database: the extension is installed by an administrator, one role owns the tables, and
     * the service uses another role through a pool of three connections.
     */
    static SearchDatabase hosted() {
        return new SearchDatabase("text_search_owner", "checkinn_hotel_app");
    }

    private SearchDatabase(String owner, String application) {
        String server = System.getenv("TEXT_SEARCH_VECTOR_SERVER");
        String name = "text_search_" + UUID.randomUUID().toString().replace("-", "");
        connect(server + "/postgres", "postgres").execute("CREATE DATABASE " + name + " OWNER " + owner);
        String url = server + "/" + name + "?currentSchema=public";
        boolean separateOwner = !owner.equals(application);
        tables = connect(url, owner);
        // Private columns exist here so that a test can prove they are never indexed.
        tables.execute("""
                CREATE TABLE provinces (id uuid PRIMARY KEY, name varchar);
                CREATE TABLE cities (id uuid PRIMARY KEY, name varchar, parent_id uuid);
                CREATE TABLE hotels (id uuid PRIMARY KEY, name varchar, description text, accommodation_type varchar, city_id uuid,
                    address jsonb NOT NULL DEFAULT '{}', is_active boolean NOT NULL DEFAULT true, approved_status varchar NOT NULL DEFAULT 'APPROVED',
                    owner_id uuid DEFAULT gen_random_uuid(), contact_email varchar DEFAULT 'private@owner.test', contact_phone varchar DEFAULT '0912345678',
                    tax_id varchar DEFAULT 'TAX-PRIVATE');
                CREATE TABLE room_types (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), hotel_id uuid, name varchar, description text,
                    capacity jsonb, amenities jsonb, is_active boolean DEFAULT true);
                CREATE TABLE hotel_amenity_categories (id uuid PRIMARY KEY, hotel_id uuid, title varchar, is_active boolean DEFAULT true);
                CREATE TABLE hotel_amenities (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), category_id uuid, title varchar, is_active boolean DEFAULT true);
                CREATE TABLE policy_category_types (id uuid PRIMARY KEY, name varchar);
                CREATE TABLE hotel_policies (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), hotel_id uuid, category_id uuid, content text, is_active boolean DEFAULT true);
                CREATE TABLE hotel_questions (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), hotel_id uuid, question varchar, answer text, is_active boolean DEFAULT true);
                CREATE TABLE hotel_reviews (id uuid PRIMARY KEY DEFAULT gen_random_uuid(), hotel_id uuid, guest_id uuid DEFAULT gen_random_uuid(),
                    title varchar, content text, status varchar DEFAULT 'PUBLISHED', created_at timestamptz DEFAULT now());
                """);
        if (separateOwner) {
            tables.execute("GRANT SELECT ON ALL TABLES IN SCHEMA public TO " + application);
            connect(url, "postgres").execute("CREATE SCHEMA extensions; CREATE EXTENSION vector WITH SCHEMA extensions;"
                    + "GRANT USAGE ON SCHEMA extensions TO " + owner + "," + application);
            var pool = new HikariDataSource();
            pool.setJdbcUrl(url);
            pool.setUsername(application);
            pool.setMaximumPoolSize(3);
            pool.setConnectionTimeout(5_000);
            dataSource = pool;
        } else {
            dataSource = new DriverManagerDataSource(url, application, "");
        }
        jdbc = new JdbcTemplate(dataSource);
        var properties = new DataSourceProperties();
        properties.setUrl(url);
        properties.setUsername(application);
        properties.setPassword("");
        schema = new SearchSchema(properties, jdbc, separateOwner ? owner : "", "");
        if (!schema.prepare()) throw new IllegalStateException("search schema is not ready");
    }

    UUID hotel(String name, String description) {
        UUID id = UUID.randomUUID();
        tables.update("INSERT INTO hotels (id, name, description, accommodation_type) VALUES (?, ?, ?, 'HOTEL')", id, name, description);
        return id;
    }

    private static JdbcTemplate connect(String url, String role) {
        return new JdbcTemplate(new DriverManagerDataSource(url, role, ""));
    }
}
