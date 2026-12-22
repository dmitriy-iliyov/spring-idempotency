package io.github.idempotency.receipt;

import io.github.idempotency.receipt.support.RequiresDocker;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@RequiresDocker
class SchemaMigrationIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("postgres:17.12-alpine")
    );

    private static JdbcClient jdbc;

    @BeforeAll
    static void migrate() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(),
                POSTGRES.getUsername(),
                POSTGRES.getPassword()
        );
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate();
        jdbc = JdbcClient.create(dataSource);
    }

    @BeforeEach
    void clean() {
        jdbc.sql("TRUNCATE receipts RESTART IDENTITY").update();
    }

    @Test
    @DisplayName("IT migrate() when the database is empty should create the receipts table")
    void migrate_whenDatabaseIsEmpty_shouldCreateReceiptsTable() {
        // when
        var tables = jdbc.sql("""
                        SELECT table_name FROM information_schema.tables
                        WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
                        """)
                .query(String.class)
                .list();

        // then
        assertThat(tables).contains("receipts");
    }

    @Test
    @DisplayName("IT insert() when a second receipt has the same ride id should be refused")
    void insert_whenSecondReceiptHasSameRideId_shouldBeRefused() {
        // given
        givenReceipt(1L, "ch_1", 2000L);

        // when / then
        assertThatThrownBy(() -> givenReceipt(1L, "ch_2", 3000L))
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause().isInstanceOfSatisfying(SQLException.class,
                        error -> assertThat(error.getSQLState()).isEqualTo("23505"));
        assertThat(jdbc.sql("SELECT count(*) FROM receipts").query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    @DisplayName("IT insert() when the amount is zero should be refused")
    void insert_whenAmountIsZero_shouldBeRefused() {
        // when / then
        assertThatThrownBy(() -> givenReceipt(1L, "ch_1", 0L))
                .isInstanceOf(DataIntegrityViolationException.class)
                .rootCause().isInstanceOfSatisfying(SQLException.class,
                        error -> assertThat(error.getSQLState()).isEqualTo("23514"));
    }

    private void givenReceipt(long rideId, String chargeId, long amount) {
        jdbc.sql("""
                        INSERT INTO receipts (ride_id, user_id, stripe_charge_id, amount, currency, charged_at)
                        VALUES (?, 1, ?, ?, 'usd', now())
                        """)
                .params(rideId, chargeId, amount)
                .update();
    }
}
