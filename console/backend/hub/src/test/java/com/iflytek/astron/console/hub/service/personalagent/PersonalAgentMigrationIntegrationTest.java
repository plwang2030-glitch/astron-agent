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
    void migrationAppliesAfterExisting167SchemaAndEnforcesEvolutionGuards() throws Exception {
        Files.writeString(migrationDirectory.resolve("V1.65__baseline.sql"),
                "CREATE TABLE migration_marker_165 (id INT PRIMARY KEY)");
        Files.writeString(migrationDirectory.resolve("V1.66__baseline.sql"),
                "CREATE TABLE migration_marker_166 (id INT PRIMARY KEY)");
        Files.writeString(migrationDirectory.resolve("V1.67__baseline.sql"),
                "CREATE TABLE migration_marker_167 (id INT PRIMARY KEY)");
        Flyway baselineFlyway = Flyway.configure()
                .dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("filesystem:" + migrationDirectory.toAbsolutePath())
                .load();
        assertEquals(3, baselineFlyway.migrate().migrationsExecuted);

        URI migration = PersonalAgentMigrationIntegrationTest.class.getClassLoader()
                .getResource("db/migration/V1.68.1__add_personal_agent.sql")
                .toURI();
        Files.copy(Path.of(migration), migrationDirectory.resolve("V1.68.1__add_personal_agent.sql"));
        URI collaborationMigration = PersonalAgentMigrationIntegrationTest.class.getClassLoader()
                .getResource("db/migration/V1.68.2__add_personal_agent_collaboration.sql")
                .toURI();
        Files.copy(Path.of(collaborationMigration),
                migrationDirectory.resolve("V1.68.2__add_personal_agent_collaboration.sql"));
        URI clockMigration = PersonalAgentMigrationIntegrationTest.class.getClassLoader()
                .getResource("db/migration/V1.68.3__add_personal_agent_deliberation_clock.sql")
                .toURI();
        Files.copy(Path.of(clockMigration),
                migrationDirectory.resolve("V1.68.3__add_personal_agent_deliberation_clock.sql"));
        URI hardeningMigration = PersonalAgentMigrationIntegrationTest.class.getClassLoader()
                .getResource("db/migration/V1.68.4__harden_personal_agent_collaboration.sql")
                .toURI();
        Files.copy(Path.of(hardeningMigration),
                migrationDirectory.resolve("V1.68.4__harden_personal_agent_collaboration.sql"));
        URI roleMigration = PersonalAgentMigrationIntegrationTest.class.getClassLoader()
                .getResource("db/migration/V1.68.5__add_personal_agent_candidate_role.sql")
                .toURI();
        Files.copy(Path.of(roleMigration),
                migrationDirectory.resolve("V1.68.5__add_personal_agent_candidate_role.sql"));
        URI critiqueMigration = PersonalAgentMigrationIntegrationTest.class.getClassLoader()
                .getResource("db/migration/V1.68.6__bind_personal_agent_critiques.sql")
                .toURI();
        Files.copy(Path.of(critiqueMigration),
                migrationDirectory.resolve("V1.68.6__bind_personal_agent_critiques.sql"));
        URI traceMigration = PersonalAgentMigrationIntegrationTest.class.getClassLoader()
                .getResource("db/migration/V1.68.7__make_personal_agent_trace_global.sql")
                .toURI();
        Files.copy(Path.of(traceMigration),
                migrationDirectory.resolve("V1.68.7__make_personal_agent_trace_global.sql"));

        Flyway flyway = Flyway.configure()
                .dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("filesystem:" + migrationDirectory.toAbsolutePath())
                .load();
        assertEquals(7, flyway.migrate().migrationsExecuted);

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
            statement.executeUpdate("""
                    INSERT INTO personal_agent_verification
                    (deliberation_id, uid, bot_id, claim, check_type, verdict, evidence_trace_id)
                    VALUES (99, 'u1', 7, 'claim one', 'SOURCE', 'VERIFIED', 'trace-once')
                    """);
            assertThrows(SQLException.class, () -> statement.executeUpdate("""
                    INSERT INTO personal_agent_verification
                    (deliberation_id, uid, bot_id, claim, check_type, verdict, evidence_trace_id)
                    VALUES (100, 'u1', 7, 'claim two', 'SOURCE', 'VERIFIED', 'trace-once')
                    """));
        }
    }
}
