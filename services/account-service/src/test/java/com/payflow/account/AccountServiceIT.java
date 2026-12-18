package com.payflow.account;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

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
    private static final KeyPair JWT_KEYS = createKeys();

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
        properties.add("payflow.jwt.private-key", () -> Base64.getEncoder().encodeToString(JWT_KEYS.getPrivate().getEncoded()));
        properties.add("payflow.jwt.public-key", () -> Base64.getEncoder().encodeToString(JWT_KEYS.getPublic().getEncoded()));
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
        assertThat(flyway.info().current().getVersion().getVersion()).isEqualTo("2");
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

    @Test
    void registrationAuthenticationOwnershipAndRefreshRotation() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            String email = "student-" + UUID.randomUUID() + "@example.test";
            String otherEmail = "other-" + UUID.randomUUID() + "@example.test";
            String password = "long-test-password-123";
            String registration = "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
            var registered = post(client, "/api/v1/auth/register", registration, null);
            assertThat(registered.statusCode()).isEqualTo(201);
            assertThat(post(client, "/api/v1/auth/register",
                    "{\"email\":\"" + email.toUpperCase() + "\",\"password\":\"" + password + "\"}", null)
                    .statusCode()).isEqualTo(409);
            assertThat(post(client, "/api/v1/auth/register",
                    "{\"email\":\"bad\",\"password\":\"short\"}", null).statusCode()).isEqualTo(400);
            assertThat(jdbc.queryForObject("select password_hash from account.users where normalized_email = ?",
                    String.class, email)).isNotEqualTo(password).startsWith("$2");

            assertThat(post(client, "/api/v1/auth/login",
                    "{\"email\":\"" + email + "\",\"password\":\"wrong\"}", null).statusCode())
                    .isEqualTo(401);
            var login = post(client, "/api/v1/auth/login", registration, null);
            assertThat(login.statusCode()).isEqualTo(200);
            var firstTokens = objectMapper.readTree(login.body());
            String access = firstTokens.path("accessToken").asText();
            String refresh = firstTokens.path("refreshToken").asText();
            assertThat(refresh).isNotBlank();
            assertThat(get(client, "/api/v1/accounts", null).statusCode()).isEqualTo(401);
            assertThat(get(client, "/api/v1/accounts", access + "invalid").statusCode()).isEqualTo(401);

            var created = post(client, "/api/v1/accounts", "{\"label\":\"Everyday\"}", access);
            assertThat(created.statusCode()).isEqualTo(201);
            var account = objectMapper.readTree(created.body());
            assertThat(account.path("provisioningState").asText()).isEqualTo("PENDING_LEDGER");
            String accountId = account.path("id").asText();
            assertThat(get(client, "/api/v1/accounts/" + accountId, access).statusCode()).isEqualTo(200);
            assertThat(get(client, "/api/v1/accounts?limit=101", access).statusCode()).isEqualTo(400);

            post(client, "/api/v1/auth/register",
                    "{\"email\":\"" + otherEmail + "\",\"password\":\"" + password + "\"}", null);
            var otherLogin = post(client, "/api/v1/auth/login",
                    "{\"email\":\"" + otherEmail + "\",\"password\":\"" + password + "\"}", null);
            String otherAccess = objectMapper.readTree(otherLogin.body()).path("accessToken").asText();
            assertThat(get(client, "/api/v1/accounts/" + accountId, otherAccess).statusCode()).isEqualTo(404);
            assertThat(objectMapper.readTree(get(client, "/api/v1/accounts", otherAccess).body()).size()).isZero();

            var rotated = post(client, "/api/v1/auth/refresh", "{\"refreshToken\":\"" + refresh + "\"}", null);
            assertThat(rotated.statusCode()).isEqualTo(200);
            String nextRefresh = objectMapper.readTree(rotated.body()).path("refreshToken").asText();
            assertThat(nextRefresh).isNotEqualTo(refresh);
            assertThat(post(client, "/api/v1/auth/refresh",
                    "{\"refreshToken\":\"" + refresh + "\"}", null).statusCode()).isEqualTo(401);
            assertThat(post(client, "/api/v1/auth/logout",
                    "{\"refreshToken\":\"" + nextRefresh + "\"}", access).statusCode()).isEqualTo(204);
            assertThat(post(client, "/api/v1/auth/refresh",
                    "{\"refreshToken\":\"" + nextRefresh + "\"}", null).statusCode()).isEqualTo(401);
        }
    }

    @Test
    void concurrentRefreshOfOneTokenCreatesOneReplacement() throws Exception {
        try (var client = HttpClient.newHttpClient()) {
            String email = "race-" + UUID.randomUUID() + "@example.test";
            String credentials = "{\"email\":\"" + email + "\",\"password\":\"long-test-password-123\"}";
            assertThat(post(client, "/api/v1/auth/register", credentials, null).statusCode()).isEqualTo(201);
            var login = post(client, "/api/v1/auth/login", credentials, null);
            String refresh = objectMapper.readTree(login.body()).path("refreshToken").asText();
            String request = "{\"refreshToken\":\"" + refresh + "\"}";
            var ready = new CountDownLatch(2);
            var start = new CountDownLatch(1);
            try (var executor = Executors.newFixedThreadPool(2)) {
                java.util.concurrent.Callable<Integer> call = () -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) throw new AssertionError("start latch timeout");
                    return post(client, "/api/v1/auth/refresh", request, null).statusCode();
                };
                var first = executor.submit(call);
                var second = executor.submit(call);
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
                start.countDown();
                assertThat(java.util.List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 401);
            }
            assertThat(jdbc.queryForObject("select count(*) from account.refresh_sessions where user_id = "
                    + "(select id from account.users where normalized_email = ?) and revoked_at is null",
                    Integer.class, email)).isEqualTo(1);
        }
    }

    private HttpResponse<String> post(HttpClient client, String path, String body, String bearer) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (bearer != null) builder.header("Authorization", "Bearer " + bearer);
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(HttpClient client, String path, String bearer) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10)).GET();
        if (bearer != null) builder.header("Authorization", "Bearer " + bearer);
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String databaseUrl(String database) {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/" + database;
    }

    private static KeyPair createKeys() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
