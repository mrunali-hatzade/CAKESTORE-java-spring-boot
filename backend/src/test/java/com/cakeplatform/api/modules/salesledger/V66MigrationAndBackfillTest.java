package com.cakeplatform.api.modules.salesledger;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class V66MigrationAndBackfillTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("cake_platform_v66_mig_test")
            .withUsername("postgres")
            .withPassword("postgres");

    @Test
    @DisplayName("M5.4: Migrates V65 -> V66 cleanly, preserves V65 data, and backfills collection_source without fabrication")
    void migratesV65ToV66AndBackfillsSafely() throws Exception {
        String jdbcUrl = postgres.getJdbcUrl();

        // 1. Migrate up to V65 first
        Flyway flywayV65 = Flyway.configure()
                .dataSource(jdbcUrl, postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target("65")
                .load();
        flywayV65.migrate();

        // 2. Seed realistic V65 records before V66 runs
        try (Connection conn = DriverManager.getConnection(jdbcUrl, postgres.getUsername(), postgres.getPassword());
             Statement st = conn.createStatement()) {
            st.executeUpdate("""
                INSERT INTO users (email, password_hash, full_name, role, status)
                VALUES ('v65owner@cakestore.test', 'hash', 'V65 Owner', 'SHOP_OWNER', 'ACTIVE')
                """);
            st.executeUpdate("""
                INSERT INTO shops (owner_id, business_name, status)
                VALUES (1, 'V65 Bakery', 'ACTIVE')
                """);
            st.executeUpdate("""
                INSERT INTO sales_entries (shop_id, source_channel, gross_amount, net_revenue, collected_amount)
                VALUES
                  (1, 'WALK_IN', 500.00, 500.00, 500.00),
                  (1, 'WHATSAPP', 300.00, 300.00, 300.00),
                  (1, 'CAKESTORE_ONLINE', 1000.00, 1000.00, 1000.00)
                """);
            st.executeUpdate("""
                INSERT INTO sales_entry_collections (shop_id, sales_entry_id, payment_method, amount)
                VALUES
                  (1, 1, 'CASH', 200.00),
                  (1, 1, 'CARD', 300.00),
                  (1, 2, 'UPI', 300.00),
                  (1, 3, 'CARD', 1000.00)
                """);
            st.executeUpdate("""
                INSERT INTO sales_ledger_adjustments (shop_id, sales_entry_id, adjustment_type, amount, reason)
                VALUES
                  (1, 1, 'REFUND', 50.00, 'Historical V65 refund'),
                  (1, 2, 'CORRECTION', 25.00, 'Historical V65 correction')
                """);
        }

        // 3. Apply V66
        Flyway flywayLatest = Flyway.configure()
                .dataSource(jdbcUrl, postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .load();
        flywayLatest.migrate();

        // 4. Verify V66 schema, backfill, and indexes
        try (Connection conn = DriverManager.getConnection(jdbcUrl, postgres.getUsername(), postgres.getPassword());
             Statement st = conn.createStatement()) {

            // Verify Flyway version 66 succeeded
            try (ResultSet rs = st.executeQuery(
                    "SELECT version, success FROM flyway_schema_history WHERE version = '66'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getBoolean("success")).isTrue();
            }

            // Verify new tables exist
            try (ResultSet rs = st.executeQuery("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema = 'public'
                  AND table_name IN ('sales_import_batches', 'sales_import_rows', 'external_order_fulfillments')
                ORDER BY table_name
                """)) {
                int count = 0;
                while (rs.next()) count++;
                assertThat(count).isEqualTo(3);
            }

            // Verify collection_source backfill
            Map<String, String> backfilled = new HashMap<>();
            try (ResultSet rs = st.executeQuery("""
                SELECT se.source_channel || ':' || c.payment_method AS key, c.collection_source
                FROM sales_entry_collections c
                JOIN sales_entries se ON c.sales_entry_id = se.id
                """)) {
                while (rs.next()) {
                    backfilled.put(rs.getString("key"), rs.getString("collection_source"));
                }
            }
            assertThat(backfilled.get("WALK_IN:CASH")).isEqualTo("BAKERY_DIRECT");
            assertThat(backfilled.get("WHATSAPP:UPI")).isEqualTo("BAKERY_DIRECT");
            assertThat(backfilled.get("CAKESTORE_ONLINE:CARD")).isEqualTo("ONLINE_GATEWAY");
            assertThat(backfilled.get("WALK_IN:CARD")).isEqualTo("UNKNOWN_LEGACY");

            // Verify partial index idx_sib_confirming_lease exists
            try (ResultSet rs = st.executeQuery(
                    "SELECT indexname FROM pg_indexes WHERE indexname = 'idx_sib_confirming_lease'")) {
                assertThat(rs.next()).isTrue();
            }

            // Verify historical V65 REFUND becomes LEGACY_UNKNOWN with NULL refunded_at, and CORRECTION stays NULL
            try (ResultSet rs = st.executeQuery("""
                SELECT adjustment_type, refund_responsibility, issued_by, refund_payment_method, refunded_at
                FROM sales_ledger_adjustments
                ORDER BY id ASC
                """)) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("adjustment_type")).isEqualTo("REFUND");
                assertThat(rs.getString("refund_responsibility")).isEqualTo("LEGACY_UNKNOWN");
                assertThat(rs.getString("issued_by")).isEqualTo("LEGACY_UNKNOWN");
                assertThat(rs.getString("refund_payment_method")).isEqualTo("LEGACY_UNKNOWN");
                assertThat(rs.getTimestamp("refunded_at")).isNull();

                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("adjustment_type")).isEqualTo("CORRECTION");
                assertThat(rs.getString("refund_responsibility")).isNull();
                assertThat(rs.getString("issued_by")).isNull();
                assertThat(rs.getString("refund_payment_method")).isNull();
                assertThat(rs.getTimestamp("refunded_at")).isNull();
            }
        }
    }
}
