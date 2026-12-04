package com.cakeplatform.api.config;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.mock.env.MockEnvironment;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class E2eDatabaseGuardTest {

    private DataSource mockDataSourceReturning(String databaseName) throws SQLException {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        PreparedStatement statement = mock(PreparedStatement.class);
        ResultSet resultSet = mock(ResultSet.class);

        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.prepareStatement("SELECT current_database()")).thenReturn(statement);
        when(statement.executeQuery()).thenReturn(resultSet);
        when(resultSet.next()).thenReturn(true);
        when(resultSet.getString(1)).thenReturn(databaseName);
        return dataSource;
    }

    @Test
    void passesWhenProfileUrlAndActualDatabaseMatchCakePlatformE2e() throws SQLException {
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:5434/cake_platform_e2e");
        env.setActiveProfiles("e2e");

        DataSource ds = mockDataSourceReturning("cake_platform_e2e");
        assertDoesNotThrow(() -> E2eDatabaseGuard.verifyIsolatedE2eDatabase(env, ds));
    }

    @Test
    void failsClosedWhenE2eProfileIsMissing() throws SQLException {
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:5434/cake_platform_e2e");
        env.setActiveProfiles("dev");

        DataSource ds = mockDataSourceReturning("cake_platform_e2e");
        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> E2eDatabaseGuard.verifyIsolatedE2eDatabase(env, ds));
        assertTrue(ex.getMessage().contains("active Spring profiles"));
    }

    @Test
    void failsClosedWhenUrlTargetsSharedCakePlatformDatabase() throws SQLException {
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:5432/cake_platform");
        env.setActiveProfiles("e2e");

        DataSource ds = mockDataSourceReturning("cake_platform");
        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> E2eDatabaseGuard.verifyIsolatedE2eDatabase(env, ds));
        assertTrue(ex.getMessage().contains("spring.datasource.url"));
    }

    @Test
    void failsClosedWhenCurrentDatabaseDoesNotMatchEvenIfUrlClaimsE2e() throws SQLException {
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:5434/cake_platform_e2e");
        env.setActiveProfiles("e2e");

        DataSource ds = mockDataSourceReturning("cake_platform");
        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> E2eDatabaseGuard.verifyIsolatedE2eDatabase(env, ds));
        assertTrue(ex.getMessage().contains("SELECT current_database()"));
    }

    @Test
    void e2eMigrationStrategyMigratesWithoutRepair() throws SQLException {
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.datasource.url", "jdbc:postgresql://localhost:5434/cake_platform_e2e");
        env.setActiveProfiles("e2e");

        DataSource ds = mockDataSourceReturning("cake_platform_e2e");
        Flyway flyway = mock(Flyway.class);

        E2eDatabaseGuard guard = new E2eDatabaseGuard(env, ds);
        FlywayMigrationStrategy strategy = guard.e2eFlywayMigrationStrategy();
        strategy.migrate(flyway);

        verify(flyway, never()).repair();
        verify(flyway).migrate();
    }
}
