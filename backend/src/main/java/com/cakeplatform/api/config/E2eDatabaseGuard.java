package com.cakeplatform.api.config;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.actuate.info.InfoContributor;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fail-closed startup guard for the E2E profile.
 * Ensures Flyway migrations and Tomcat startup cannot proceed under the e2e profile
 * unless the backend is genuinely connected to 'cake_platform_e2e'.
 */
@Configuration
@Profile("e2e")
@RequiredArgsConstructor
@Slf4j
public class E2eDatabaseGuard {

    public static final String REQUIRED_E2E_PROFILE = "e2e";
    public static final String REQUIRED_E2E_DATABASE = "cake_platform_e2e";
    private static final Pattern JDBC_DB_PATTERN =
            Pattern.compile("^jdbc:postgresql://[^/]+/([^?;]+)(?:[?;].*)?$");

    private final Environment environment;
    private final DataSource dataSource;

    @PostConstruct
    public void validateOnStartup() {
        verifyIsolatedE2eDatabase(environment, dataSource);
        log.info("[E2E_DB_GUARD] Verified isolated E2E database '{}'.", REQUIRED_E2E_DATABASE);
    }

    @Bean
    @Primary
    FlywayMigrationStrategy e2eFlywayMigrationStrategy() {
        return flyway -> {
            verifyIsolatedE2eDatabase(environment, dataSource);
            flyway.migrate();
        };
    }

    @Bean
    InfoContributor e2eInfoContributor() {
        return builder -> builder.withDetail("e2e", Map.of(
                "profileActive", true,
                "database", REQUIRED_E2E_DATABASE,
                "isolated", true
        ));
    }

    /**
     * Reusable fail-closed guard for E2E startup, seeding, and cleanup helpers.
     */
    public static void verifyIsolatedE2eDatabase(Environment environment, DataSource dataSource) {
        if (environment == null || dataSource == null) {
            throw new IllegalStateException("E2E database guard requires non-null Environment and DataSource.");
        }

        boolean hasE2eProfile = Arrays.stream(environment.getActiveProfiles())
                .anyMatch(REQUIRED_E2E_PROFILE::equals);
        if (!hasE2eProfile) {
            throw new IllegalStateException(
                    "E2E database guard aborted: active Spring profiles do not include 'e2e'.");
        }

        String configuredUrl = environment.getProperty("spring.datasource.url", "");
        String parsedDb = extractDatabaseName(configuredUrl);
        if (!REQUIRED_E2E_DATABASE.equals(parsedDb)) {
            throw new IllegalStateException(
                    "E2E database guard aborted: spring.datasource.url must target '"
                            + REQUIRED_E2E_DATABASE + "', found '" + parsedDb + "'.");
        }

        String actualDatabase = queryCurrentDatabase(dataSource);
        if (!REQUIRED_E2E_DATABASE.equals(actualDatabase)) {
            throw new IllegalStateException(
                    "E2E database guard aborted: SELECT current_database() returned '"
                            + actualDatabase + "' instead of '" + REQUIRED_E2E_DATABASE + "'.");
        }
    }

    static String extractDatabaseName(String jdbcUrl) {
        if (jdbcUrl == null || jdbcUrl.isBlank()) {
            return "";
        }
        Matcher matcher = JDBC_DB_PATTERN.matcher(jdbcUrl.trim());
        return matcher.matches() ? matcher.group(1) : "";
    }

    private static String queryCurrentDatabase(DataSource dataSource) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT current_database()");
             ResultSet resultSet = statement.executeQuery()) {
            if (resultSet.next()) {
                return resultSet.getString(1);
            }
            throw new IllegalStateException(
                    "E2E database guard aborted: SELECT current_database() returned no rows.");
        } catch (SQLException ex) {
            throw new IllegalStateException(
                    "E2E database guard aborted: failed to verify PostgreSQL current_database().", ex);
        }
    }
}
