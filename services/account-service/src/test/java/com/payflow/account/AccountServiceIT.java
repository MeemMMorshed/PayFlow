package com.payflow.account;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
class AccountServiceIT {

    private static final String APP_PASSWORD = UUID.randomUUID().toString();
    private static final String MIGRATION_PASSWORD = UUID.randomUUID().toString();

    @Container
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(System.getProperty("payflow.postgres.image"))
                    .withDatabaseName("postgres")
                    .withUsername("postgres")
                    .withPassword(UUID.randomUUID().toString())
                    .withEnv("ACCOUNT_DB_PASSWORD", APP_PASSWORD)
                    .withEnv("ACCOUNT_DB_MIGRATION_PASSWORD", MIGRATION_PASSWORD)
                    .withEnv("LEDGER_DB_PASSWORD", APP_PASSWORD)
                    .withEnv("LEDGER_DB_MIGRATION_PASSWORD", MIGRATION_PASSWORD)
                    .withCopyFileToContainer(MountableFile.forHostPath(
                            Path.of(System.getProperty("payflow.root"),
                                    "infrastructure/compose/postgres/init-databases.sh")),
                            "/docker-entrypoint-initdb.d/10-payflow.sh");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry properties) {
        properties.add("spring.datasource.url", () -> databaseUrl("payflow_account"));
        properties.add("spring.datasource.username", () -> "payflow_account_app");
        properties.add("spring.datasource.password", () -> APP_PASSWORD);
        properties.add("spring.flyway.url", () -> databaseUrl("payflow_account"));
        properties.add("spring.flyway.user", () -> "payflow_account_migrator");
        properties.add("spring.flyway.password", () -> MIGRATION_PASSWORD);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Flyway flyway;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void runsAndValidatesMigrationWithoutReapplyingIt() {
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("1");
        flyway.validate();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }

    @Test
    void connectsWithTheRuntimeRoleAndOwnedSchema() {
        assertThat(jdbc.queryForObject("select current_database()", String.class))
                .isEqualTo("payflow_account");
        assertThat(jdbc.queryForObject("select current_user", String.class))
                .isEqualTo("payflow_account_app");
        assertThat(jdbc.queryForObject("select current_schema()", String.class))
                .isEqualTo("account");
        assertThat(jdbc.queryForObject(
                "select rolsuper or rolcreatedb or rolcreaterole from pg_roles where rolname = current_user",
                Boolean.class)).isFalse();
    }

    @Test
    void runtimeCannotCreateTablesOrReadMigrationHistory() throws Exception {
        try (var connection = DriverManager.getConnection(
                databaseUrl("payflow_account"), "payflow_account_app", APP_PASSWORD);
                var statement = connection.createStatement()) {
            assertThatThrownBy(() -> statement.execute("create table account.forbidden (id bigint)"))
                    .isInstanceOf(SQLException.class)
                    .extracting(exception -> ((SQLException) exception).getSQLState())
                    .isEqualTo("42501");
            assertThatThrownBy(() -> statement.execute("select * from public.flyway_schema_history"))
                    .isInstanceOf(SQLException.class)
                    .extracting(exception -> ((SQLException) exception).getSQLState())
                    .isEqualTo("42501");
        }
    }

    @Test
    void runtimeCannotConnectToTheOtherServiceDatabase() {
        assertThatThrownBy(() -> {
            try (var ignored = DriverManager.getConnection(
                    databaseUrl("payflow_ledger"), "payflow_account_app", APP_PASSWORD)) {
                // A successful connection is a failure of database isolation.
            }
        }).isInstanceOf(SQLException.class)
                .extracting(exception -> ((SQLException) exception).getSQLState())
                .isEqualTo("42501");
    }

    @Test
    void servesHealthyProbesWithoutExposingDetails() throws Exception {
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()) {
            for (String path : new String[] {"", "/liveness", "/readiness"}) {
                var request = HttpRequest.newBuilder(
                                URI.create("http://localhost:" + port + "/actuator/health" + path))
                        .timeout(Duration.ofSeconds(5)).GET().build();
                var response = client.send(request, HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).isEqualTo(200);
                var health = objectMapper.readTree(response.body());
                assertThat(health.path("status").asText()).isEqualTo("UP");
                assertThat(health.has("components")).isFalse();
                assertThat(health.has("details")).isFalse();
                assertThat(response.headers().firstValue("set-cookie")).isEmpty();
            }
        }
    }

    private static String databaseUrl(String database) {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/" + database;
    }
}
