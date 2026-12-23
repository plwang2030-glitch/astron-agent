package com.iflytek.astron.console.hub.service.personalagent;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Testcontainers(disabledWithoutDocker = true)
class PersonalAgentMigrationIntegrationTest {
    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36")
            .withDatabaseName("astron_personal_agent")
            .withUsername("astron")
            .withPassword("astron-test");

    @TempDir
    Path migrationDirectory;

    @Test
    void migrationAppliesOnMySqlAndEnforcesEvolutionGuards() throws Exception {
        URI migration = PersonalAgentMigrationIntegrationTest.class.getClassLoader()
                .getResource("db/migration/V1.65.1__add_personal_agent.sql")
                .toURI();
        Files.copy(Path.of(migration), migrationDirectory.resolve("V1.65.1__add_personal_agent.sql"));

        Flyway flyway = Flyway.configure()
                .dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("filesystem:" + migrationDirectory.toAbsolutePath())
                .load();
        assertEquals(1, flyway.migrate().migrationsExecuted);

        try (Connection connection = DriverManager.getConnection(
                MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
                Statement statement = connection.createStatement()) {
            statement.executeUpdate("""
                    INSERT INTO personal_agent_profile
                    (uid, bot_id, preferences_json, revision)
                    VALUES ('u1', 7, JSON_OBJECT('style', 'concise'), 1)
                    """);
            statement.executeUpdate("""
                    INSERT INTO personal_agent_policy_version
                    (uid, bot_id, version, policy_json, status)
                    VALUES ('u1', 7, 1, JSON_OBJECT('rule', 'confirm'), 'ACTIVE')
                    """);
            assertThrows(SQLException.class, () -> statement.executeUpdate("""
                    INSERT INTO personal_agent_policy_version
                    (uid, bot_id, version, policy_json, status)
                    VALUES ('u1', 7, 2, JSON_OBJECT('rule', 'auto'), 'ACTIVE')
                    """));
            statement.executeUpdate("""
                    INSERT INTO personal_agent_evolution_proposal
                    (uid, bot_id, candidate_policy_json, rationale, candidate_hash, status)
                    VALUES ('u1', 7, JSON_OBJECT('rule', 'ask'), 'evidence', 'same', 'PENDING')
                    """);
            assertThrows(SQLException.class, () -> statement.executeUpdate("""
                    INSERT INTO personal_agent_evolution_proposal
                    (uid, bot_id, candidate_policy_json, rationale, candidate_hash, status)
                    VALUES ('u1', 7, JSON_OBJECT('rule', 'ask-again'), 'duplicate', 'same', 'PENDING')
                    """));
        }
    }
}
