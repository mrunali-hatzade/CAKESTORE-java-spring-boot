package com.cakeplatform.api.modules.salesledger;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
class V68MigrationAndBackfillTest {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("cake_platform_v68_mig_test")
            .withUsername("postgres")
            .withPassword("postgres");

    @Test
    @DisplayName("Stage 1.3 (Test B): Migrates V67 -> V68 cleanly, backfills unambiguous fees, preserves UNKNOWN_LEGACY and NULL allocations")
    void migratesV67ToV68AndBackfillsWithoutFabrication() throws Exception {
        String jdbcUrl = postgres.getJdbcUrl();

        // 1. Migrate up to V67 (schema immediately before V68)
        Flyway flywayV67 = Flyway.configure()
                .dataSource(jdbcUrl, postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .target("67")
                .load();
        flywayV67.migrate();

        // 2. Seed representative V67 records before V68 runs
        try (Connection conn = DriverManager.getConnection(jdbcUrl, postgres.getUsername(), postgres.getPassword());
             Statement st = conn.createStatement()) {
            st.executeUpdate("""
                INSERT INTO users (email, password_hash, full_name, role, status)
                VALUES ('v67owner@cakestore.test', 'hash', 'V67 Owner', 'SHOP_OWNER', 'ACTIVE')
                """);
            st.executeUpdate("""
                INSERT INTO shops (owner_id, business_name, status)
                VALUES (1, 'V67 Bakery', 'ACTIVE')
                """);
            st.executeUpdate("""
                INSERT INTO sales_entries (
                    shop_id, source_channel, external_reference,
                    gross_amount, net_revenue, collected_amount,
                    platform_fee_amount, gateway_fee_amount,
                    bakery_direct_collected, aggregator_collected, card_acquirer_collected,
                    expected_aggregator_settlement, expected_card_acquirer_settlement, expected_settlement_amount
                )
                VALUES
                  -- 1. Zero-fee entry
                  (1, 'ZOMATO', 'V67-ZERO', 500.00, 500.00, 500.00, 0.00, 0.00, 0.00, 500.00, 0.00, 500.00, 0.00, 500.00),
                  -- 2. Unambiguous aggregator-only fee entry
                  (1, 'ZOMATO', 'V67-AGG', 1000.00, 1000.00, 1000.00, 150.00, 20.00, 0.00, 1000.00, 0.00, 830.00, 0.00, 830.00),
                  -- 3. Unambiguous card-acquirer-only fee entry
                  (1, 'WALK_IN', 'V67-CARD', 500.00, 500.00, 500.00, 5.00, 10.00, 500.00, 0.00, 500.00, 0.00, 485.00, 485.00),
                  -- 4. Mixed-category non-zero fee entry
                  (1, 'ZOMATO', 'V67-MIX', 1000.00, 1000.00, 1000.00, 50.00, 10.00, 300.00, 700.00, 300.00, 640.00, 300.00, 940.00),
                  -- 5. Unclassified non-zero fee entry (no aggregator or card-acquirer collections)
                  (1, 'OTHER', 'V67-UNCLS', 400.00, 400.00, 400.00, 25.00, 0.00, 0.00, 0.00, 0.00, 0.00, 0.00, 0.00)
                """);

            st.executeUpdate("""
                INSERT INTO sales_settlement_batches (shop_id, source_channel, payout_reference, net_payout_amount, discrepancy_amount, reconciliation_status)
                VALUES (1, 'ZOMATO', 'V67-BATCH-1', 1000.00, 0.00, 'MATCHED')
                """);
            st.executeUpdate("""
                INSERT INTO sales_settlement_allocations (shop_id, settlement_batch_id, sales_entry_id, allocated_amount)
                VALUES
                  (1, 1, 2, 830.00),
                  (1, 1, 3, 170.00)
                """);
        }

        // 3. Apply V68 and validate idempotent Flyway state
        Flyway flywayLatest = Flyway.configure()
                .dataSource(jdbcUrl, postgres.getUsername(), postgres.getPassword())
                .locations("classpath:db/migration")
                .load();
        flywayLatest.migrate();
        flywayLatest.validate();
        assertThat(flywayLatest.migrate().migrationsExecuted).isZero();

        // 4. Verify V68 backfill and preserved historical records
        try (Connection conn = DriverManager.getConnection(jdbcUrl, postgres.getUsername(), postgres.getPassword());
             Statement st = conn.createStatement()) {

            try (ResultSet rs = st.executeQuery(
                    "SELECT version, success FROM flyway_schema_history WHERE version = '68'")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getBoolean("success")).isTrue();
            }

            try (ResultSet rs = st.executeQuery("""
                    SELECT external_reference, fee_attribution_status,
                           platform_fee_amount, gateway_fee_amount,
                           aggregator_platform_fee_amount, aggregator_gateway_fee_amount, card_acquirer_fee_amount
                    FROM sales_entries
                    ORDER BY id ASC
                    """)) {
                // 1. V67-ZERO -> EXPLICIT (all 0.00)
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("external_reference")).isEqualTo("V67-ZERO");
                assertThat(rs.getString("fee_attribution_status")).isEqualTo("EXPLICIT");
                assertThat(rs.getBigDecimal("aggregator_platform_fee_amount")).isEqualByComparingTo("0.00");

                // 2. V67-AGG -> EXPLICIT (150.00, 20.00, 0.00)
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("external_reference")).isEqualTo("V67-AGG");
                assertThat(rs.getString("fee_attribution_status")).isEqualTo("EXPLICIT");
                assertThat(rs.getBigDecimal("platform_fee_amount")).isEqualByComparingTo("150.00");
                assertThat(rs.getBigDecimal("gateway_fee_amount")).isEqualByComparingTo("20.00");
                assertThat(rs.getBigDecimal("aggregator_platform_fee_amount")).isEqualByComparingTo("150.00");
                assertThat(rs.getBigDecimal("aggregator_gateway_fee_amount")).isEqualByComparingTo("20.00");
                assertThat(rs.getBigDecimal("card_acquirer_fee_amount")).isEqualByComparingTo("0.00");

                // 3. V67-CARD -> EXPLICIT (0.00, 0.00, 15.00)
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("external_reference")).isEqualTo("V67-CARD");
                assertThat(rs.getString("fee_attribution_status")).isEqualTo("EXPLICIT");
                assertThat(rs.getBigDecimal("platform_fee_amount")).isEqualByComparingTo("5.00");
                assertThat(rs.getBigDecimal("gateway_fee_amount")).isEqualByComparingTo("10.00");
                assertThat(rs.getBigDecimal("aggregator_platform_fee_amount")).isEqualByComparingTo("0.00");
                assertThat(rs.getBigDecimal("aggregator_gateway_fee_amount")).isEqualByComparingTo("0.00");
                assertThat(rs.getBigDecimal("card_acquirer_fee_amount")).isEqualByComparingTo("15.00");

                // 4. V67-MIX -> UNKNOWN_LEGACY (legacy fees preserved, category fees 0.00)
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("external_reference")).isEqualTo("V67-MIX");
                assertThat(rs.getString("fee_attribution_status")).isEqualTo("UNKNOWN_LEGACY");
                assertThat(rs.getBigDecimal("platform_fee_amount")).isEqualByComparingTo("50.00");
                assertThat(rs.getBigDecimal("gateway_fee_amount")).isEqualByComparingTo("10.00");
                assertThat(rs.getBigDecimal("aggregator_platform_fee_amount")).isEqualByComparingTo("0.00");
                assertThat(rs.getBigDecimal("aggregator_gateway_fee_amount")).isEqualByComparingTo("0.00");
                assertThat(rs.getBigDecimal("card_acquirer_fee_amount")).isEqualByComparingTo("0.00");

                // 5. V67-UNCLS -> UNKNOWN_LEGACY (legacy fees preserved, category fees 0.00)
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("external_reference")).isEqualTo("V67-UNCLS");
                assertThat(rs.getString("fee_attribution_status")).isEqualTo("UNKNOWN_LEGACY");
                assertThat(rs.getBigDecimal("platform_fee_amount")).isEqualByComparingTo("25.00");
                assertThat(rs.getBigDecimal("aggregator_platform_fee_amount")).isEqualByComparingTo("0.00");
                assertThat(rs.getBigDecimal("card_acquirer_fee_amount")).isEqualByComparingTo("0.00");
            }

            // Verify existing batch and allocations remain intact with NULL settlement_category
            try (ResultSet rs = st.executeQuery("SELECT settlement_category FROM sales_settlement_batches WHERE id = 1")) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("settlement_category")).isNull();
            }

            int allocCount = 0;
            try (ResultSet rs = st.executeQuery("SELECT allocated_amount, settlement_category FROM sales_settlement_allocations ORDER BY id ASC")) {
                while (rs.next()) {
                    allocCount++;
                    assertThat(rs.getString("settlement_category")).isNull();
                    assertThat(rs.getBigDecimal("allocated_amount")).isGreaterThan(BigDecimal.ZERO);
                }
            }
            assertThat(allocCount).isEqualTo(2);
        }
    }
}
