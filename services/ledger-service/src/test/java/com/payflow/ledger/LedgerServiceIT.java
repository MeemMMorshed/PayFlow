package com.payflow.ledger;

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
import java.util.UUID;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.payflow.ledger.posting.PostingService;
import com.payflow.ledger.posting.ReconciliationService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.JWKSet;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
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
class LedgerServiceIT {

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
        properties.add("spring.datasource.url", () -> databaseUrl("payflow_ledger"));
        properties.add("spring.datasource.username", () -> "payflow_ledger_app");
        properties.add("spring.datasource.password", () -> APP_PASSWORD);
        properties.add("spring.flyway.url", () -> databaseUrl("payflow_ledger"));
        properties.add("spring.flyway.user", () -> "payflow_ledger_migrator");
        properties.add("spring.flyway.password", () -> MIGRATION_PASSWORD);
        properties.add("payflow.jwt.public-key", () -> Base64.getEncoder()
                .encodeToString(JWT_KEYS.getPublic().getEncoded()));
        properties.add("spring.datasource.hikari.connection-timeout", () -> "15000");
    }

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private Flyway flyway;

    @Autowired
    private PostingService posting;

    @Autowired
    private ReconciliationService reconciliation;

    @Autowired
    private PlatformTransactionManager transactionManager;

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
                .isEqualTo("payflow_ledger");
        assertThat(jdbc.queryForObject("select current_user", String.class))
                .isEqualTo("payflow_ledger_app");
        assertThat(jdbc.queryForObject("select current_schema()", String.class))
                .isEqualTo("ledger");
        assertThat(jdbc.queryForObject(
                "select rolsuper or rolcreatedb or rolcreaterole from pg_roles where rolname = current_user",
                Boolean.class)).isFalse();
    }

    @Test
    void runtimeCannotCreateTablesOrReadMigrationHistory() throws Exception {
        try (var connection = DriverManager.getConnection(
                databaseUrl("payflow_ledger"), "payflow_ledger_app", APP_PASSWORD);
                var statement = connection.createStatement()) {
            assertThatThrownBy(() -> statement.execute("create table ledger.forbidden (id bigint)"))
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
                    databaseUrl("payflow_account"), "payflow_ledger_app", APP_PASSWORD)) {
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
    void fundingAndTransferCreateBalancedImmutableJournals() {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        UUID aliceAccount = UUID.randomUUID();
        UUID bobAccount = UUID.randomUUID();
        posting.provisionInactive(aliceAccount, alice);
        posting.provisionInactive(bobAccount, bob);
        posting.provisionInactive(aliceAccount, alice);
        posting.activate(aliceAccount);
        posting.activate(bobAccount);

        UUID fundingId = UUID.randomUUID();
        var funding = posting.fund(fundingId, alice, aliceAccount, 1_000);
        assertThat(funding.status()).isEqualTo("SUCCEEDED");
        assertThat(posting.fund(fundingId, alice, aliceAccount, 1_000)).isEqualTo(funding);
        assertThatThrownBy(() -> posting.fund(fundingId, alice, aliceAccount, 900))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("different payload");

        var transfer = posting.transfer(UUID.randomUUID(), alice, aliceAccount, bobAccount, 700);
        assertThat(transfer.status()).isEqualTo("SUCCEEDED");
        assertThat(balance(aliceAccount)).isEqualTo(300);
        assertThat(balance(bobAccount)).isEqualTo(700);
        assertThat(balance(PostingService.CLEARING_ACCOUNT)).isGreaterThanOrEqualTo(1_000);
        for (UUID journal : new UUID[] {funding.journalId(), transfer.journalId()}) {
            assertThat(jdbc.queryForObject("""
                    select sum(case when side = 'DEBIT' then amount_minor else -amount_minor end)
                    from ledger.entries where journal_id = ?
                    """, Long.class, journal)).isZero();
            assertThat(jdbc.queryForObject("select count(*) from ledger.entries where journal_id = ?",
                    Integer.class, journal)).isEqualTo(2);
            assertThatThrownBy(() -> jdbc.update("""
                    insert into ledger.entries(id, journal_id, account_id, side, amount_minor)
                    values (?, ?, ?, 'DEBIT', 1)
                    """, UUID.randomUUID(), journal, aliceAccount)).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        }
        assertThatThrownBy(() -> jdbc.update("delete from ledger.entries where journal_id = ?", transfer.journalId()))
                .hasRootCauseInstanceOf(SQLException.class)
                .satisfies(error -> assertThat(((SQLException) error.getCause()).getSQLState()).isEqualTo("42501"));
    }

    @Test
    void databaseRejectsUnbalancedJournalAtCommit() {
        UUID owner = UUID.randomUUID();
        UUID customer = UUID.randomUUID();
        posting.provisionInactive(customer, owner);
        UUID operation = UUID.randomUUID();
        UUID journal = UUID.randomUUID();
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(ignored -> {
            jdbc.update("""
                    insert into ledger.operation_results(operation_id, request_fingerprint, operation_type, status)
                    values (?, ?, 'TRANSFER', 'PENDING')
                    """, operation, "0".repeat(64));
            jdbc.update("""
                    insert into ledger.journals(id, operation_id, currency, journal_type, status)
                    values (?, ?, 'CAD', 'TRANSFER', 'DRAFT')
                    """, journal, operation);
            jdbc.update("""
                    insert into ledger.entries(id, journal_id, account_id, side, amount_minor)
                    values (?, ?, ?, 'DEBIT', 10)
                    """, UUID.randomUUID(), journal, customer);
            jdbc.update("update ledger.journals set status = 'POSTED' where id = ?", journal);
        })).hasRootCauseInstanceOf(SQLException.class);
        assertThat(jdbc.queryForObject("select count(*) from ledger.journals where id = ?",
                Integer.class, journal)).isZero();
    }

    @Test
    void insufficientFundsAreDurableAndCannotBecomeSuccessfulOnReplay() {
        UUID owner = UUID.randomUUID();
        UUID source = UUID.randomUUID();
        UUID recipient = UUID.randomUUID();
        posting.provisionInactive(source, owner);
        posting.provisionInactive(recipient, UUID.randomUUID());
        posting.activate(source);
        posting.activate(recipient);
        UUID operation = UUID.randomUUID();
        var rejected = posting.transfer(operation, owner, source, recipient, 500);
        assertThat(rejected.status()).isEqualTo("REJECTED");
        assertThat(rejected.code()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(rejected.journalId()).isNull();
        posting.fund(UUID.randomUUID(), owner, source, 1_000);
        assertThat(posting.transfer(operation, owner, source, recipient, 500)).isEqualTo(rejected);
        assertThat(balance(source)).isEqualTo(1_000);
        assertThat(balance(recipient)).isZero();
    }

    @Test
    void concurrentDebitsCannotOverdrawSource() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID source = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        UUID carol = UUID.randomUUID();
        posting.provisionInactive(source, owner);
        posting.provisionInactive(bob, UUID.randomUUID());
        posting.provisionInactive(carol, UUID.randomUUID());
        posting.activate(source);
        posting.activate(bob);
        posting.activate(carol);
        posting.fund(UUID.randomUUID(), owner, source, 1_000);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<PostingService.Result> toBob = () -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new AssertionError("start latch timeout");
                return posting.transfer(UUID.randomUUID(), owner, source, bob, 700);
            };
            java.util.concurrent.Callable<PostingService.Result> toCarol = () -> {
                ready.countDown();
                if (!start.await(10, TimeUnit.SECONDS)) throw new AssertionError("start latch timeout");
                return posting.transfer(UUID.randomUUID(), owner, source, carol, 700);
            };
            var first = executor.submit(toBob);
            var second = executor.submit(toCarol);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(java.util.List.of(first.get().status(), second.get().status()))
                    .containsExactlyInAnyOrder("SUCCEEDED", "REJECTED");
        }
        assertThat(balance(source)).isEqualTo(300);
        assertThat(balance(bob) + balance(carol)).isEqualTo(700);
    }

    @Test
    void reconciliationDetectsProjectionDriftWithoutChangingEntries() {
        UUID owner = UUID.randomUUID();
        UUID account = UUID.randomUUID();
        posting.provisionInactive(account, owner);
        posting.activate(account);
        posting.fund(UUID.randomUUID(), owner, account, 400);
        assertThat(reconciliation.balanceDifferences()).isEmpty();
        jdbc.update("update ledger.balances set amount_minor = amount_minor + 1 where account_id = ?", account);
        try {
            assertThat(reconciliation.balanceDifferences()).contains(
                    new ReconciliationService.Finding(account, 401, java.math.BigDecimal.valueOf(400)));
        } finally {
            jdbc.update("update ledger.balances set amount_minor = amount_minor - 1 where account_id = ?", account);
        }
        assertThat(reconciliation.balanceDifferences()).isEmpty();
    }

    @Test
    void authenticatedReadsExposeOnlyOwnedBalancesAndEntries() throws Exception {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        UUID aliceAccount = UUID.randomUUID();
        UUID bobAccount = UUID.randomUUID();
        posting.provisionInactive(aliceAccount, alice);
        posting.provisionInactive(bobAccount, bob);
        posting.activate(aliceAccount);
        posting.activate(bobAccount);
        posting.fund(UUID.randomUUID(), alice, aliceAccount, 1_000);
        UUID journal = posting.transfer(UUID.randomUUID(), alice, aliceAccount, bobAccount, 250).journalId();
        try (var client = HttpClient.newHttpClient()) {
            String aliceJwt = token(alice);
            String bobJwt = token(bob);
            assertThat(read(client, "/api/v1/accounts/" + aliceAccount + "/balance", null).statusCode()).isEqualTo(401);
            var own = read(client, "/api/v1/accounts/" + aliceAccount + "/balance", aliceJwt);
            assertThat(own.statusCode()).isEqualTo(200);
            assertThat(json.readTree(own.body()).path("amountMinor").asLong()).isEqualTo(750);
            assertThat(read(client, "/api/v1/accounts/" + aliceAccount + "/balance", bobJwt)
                    .statusCode()).isEqualTo(404);
            var history = read(client, "/api/v1/accounts/" + aliceAccount + "/transactions", aliceJwt);
            assertThat(history.statusCode()).isEqualTo(200);
            assertThat(json.readTree(history.body()).size()).isEqualTo(2);
            var aliceEvidence = read(client, "/api/v1/ledger/journals/" + journal, aliceJwt);
            assertThat(aliceEvidence.statusCode()).isEqualTo(200);
            assertThat(json.readTree(aliceEvidence.body()).path("side").asText()).isEqualTo("DEBIT");
            var bobEvidence = read(client, "/api/v1/ledger/journals/" + journal, bobJwt);
            assertThat(bobEvidence.statusCode()).isEqualTo(200);
            assertThat(json.readTree(bobEvidence.body()).path("side").asText()).isEqualTo("CREDIT");
            assertThat(read(client, "/api/v1/ledger/journals/" + journal, token(UUID.randomUUID()))
                    .statusCode()).isEqualTo(404);
            assertThat(read(client, "/api/v1/accounts/" + aliceAccount + "/transactions?limit=101", aliceJwt)
                    .statusCode()).isEqualTo(400);
        }
    }

    private HttpResponse<String> read(HttpClient client, String path, String bearer) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(5)).GET();
        if (bearer != null) builder.header("Authorization", "Bearer " + bearer);
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String token(UUID userId) {
        var publicKey = (java.security.interfaces.RSAPublicKey) JWT_KEYS.getPublic();
        var privateKey = (java.security.interfaces.RSAPrivateKey) JWT_KEYS.getPrivate();
        var jwk = new RSAKey.Builder(publicKey).privateKey(privateKey).build();
        var encoder = new NimbusJwtEncoder((selector, context) -> selector.select(new JWKSet(jwk)));
        var now = java.time.Instant.now();
        var claims = JwtClaimsSet.builder().issuer("payflow-local").audience(java.util.List.of("payflow-api"))
                .subject(userId.toString()).issuedAt(now).expiresAt(now.plusSeconds(300))
                .claim("roles", java.util.List.of("CUSTOMER")).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims))
                .getTokenValue();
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

    private long balance(UUID account) {
        return jdbc.queryForObject("select amount_minor from ledger.balances where account_id = ?",
                Long.class, account);
    }

    private static String databaseUrl(String database) {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":"
                + POSTGRES.getMappedPort(5432) + "/" + database;
    }
}
