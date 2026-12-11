package io.github.idempotency.ride.booking;

import io.github.idempotency.ride.support.RequiresDocker;
import io.github.idempotency.ride.support.TestImages;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static io.github.idempotency.ride.booking.TestRides.CHARGED_AT;
import static io.github.idempotency.ride.booking.TestRides.KEY;
import static io.github.idempotency.ride.booking.TestRides.ORIGIN;
import static io.github.idempotency.ride.booking.TestRides.TARGET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Testcontainers
@RequiresDocker
class RideRepositoryIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(TestImages.POSTGRES);

    private static JdbcClient jdbc;

    private final RideRepository tested = new RideRepository(jdbc);
    private long userId;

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
    void setUp() {
        jdbc.sql("TRUNCATE audit_records, rides, users RESTART IDENTITY CASCADE").update();
        userId = jdbc.sql("INSERT INTO users (email, stripe_customer_id) VALUES ('rider@example.com', 'cus_rider') "
                        + "RETURNING id")
                .query(Long.class)
                .single();
    }

    @Test
    @DisplayName("IT insertIfAbsent() when the key is new should store an uncharged ride and return it")
    void insertIfAbsent_whenKeyIsNew_shouldStoreUnchargedRideAndReturnIt() {
        // when
        Optional<Ride> stored = tested.insertIfAbsent(newRide(KEY));

        // then
        assertThat(stored).hasValueSatisfying(ride -> {
            assertThat(ride.id()).isPositive();
            assertThat(ride.userId()).isEqualTo(userId);
            assertThat(ride.idempotencyKey()).isEqualTo(KEY);
            assertThat(ride.origin().samePlaceAs(ORIGIN)).isTrue();
            assertThat(ride.target().samePlaceAs(TARGET)).isTrue();
            assertThat(ride.amount()).isEqualTo(2000L);
            assertThat(ride.currency()).isEqualTo("usd");
            assertThat(ride.stripeChargeId()).isNull();
            assertThat(ride.chargedAt()).isNull();
            assertThat(ride.createdAt()).isNotNull();
        });
    }

    @Test
    @DisplayName("IT insertIfAbsent() when a ride already holds the key should return empty and store nothing")
    void insertIfAbsent_whenRideAlreadyHoldsKey_shouldReturnEmptyAndStoreNothing() {
        // given
        tested.insertIfAbsent(newRide(KEY));

        // when
        Optional<Ride> stored = tested.insertIfAbsent(newRide(KEY));

        // then
        assertThat(stored).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM rides").query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    @DisplayName("IT findByIdempotencyKey() when a ride holds the key should return it")
    void findByIdempotencyKey_whenRideHoldsKey_shouldReturnIt() {
        // given
        Ride stored = tested.insertIfAbsent(newRide(KEY)).orElseThrow();

        // when
        Optional<Ride> found = tested.findByIdempotencyKey(KEY);

        // then
        assertThat(found).contains(stored);
    }

    @Test
    @DisplayName("IT findByIdempotencyKey() when no ride holds the key should return empty")
    void findByIdempotencyKey_whenNoRideHoldsKey_shouldReturnEmpty() {
        // when
        Optional<Ride> found = tested.findByIdempotencyKey(UUID.randomUUID());

        // then
        assertThat(found).isEmpty();
    }

    @Test
    @DisplayName("IT markCharged() when the ride has no charge yet should record the charge and its time")
    void markCharged_whenRideHasNoChargeYet_shouldRecordChargeAndItsTime() {
        // given
        Ride stored = tested.insertIfAbsent(newRide(KEY)).orElseThrow();

        // when
        ChargeRecord record = tested.markCharged(stored.id(), "ch_123", CHARGED_AT);

        // then
        assertThat(record.recorded()).isTrue();
        Ride charged = record.ride();
        assertThat(charged.stripeChargeId()).isEqualTo("ch_123");
        assertThat(charged.chargedAt()).isEqualTo(CHARGED_AT);
        assertThat(charged.isCharged()).isTrue();
        assertThat(tested.findByIdempotencyKey(KEY)).contains(charged);
    }

    @Test
    @DisplayName("IT markCharged() when the same charge is recorded again should answer the ride as first charged")
    void markCharged_whenSameChargeIsRecordedAgain_shouldAnswerRideAsFirstCharged() {
        // given
        Ride stored = tested.insertIfAbsent(newRide(KEY)).orElseThrow();
        Ride first = tested.markCharged(stored.id(), "ch_123", CHARGED_AT).ride();

        // when
        ChargeRecord again = tested.markCharged(stored.id(), "ch_123", CHARGED_AT.plusSeconds(90));

        // then
        assertThat(again.recorded()).isFalse();
        assertThat(again.ride()).isEqualTo(first);
        assertThat(again.ride().chargedAt()).isEqualTo(CHARGED_AT);
    }

    @Test
    @DisplayName("IT markCharged() when the ride carries another charge should throw and keep the first charge")
    void markCharged_whenRideCarriesAnotherCharge_shouldThrowAndKeepFirstCharge() {
        // given
        Ride stored = tested.insertIfAbsent(newRide(KEY)).orElseThrow();
        tested.markCharged(stored.id(), "ch_first", CHARGED_AT);

        // when / then
        assertThatThrownBy(() -> tested.markCharged(stored.id(), "ch_second", CHARGED_AT))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Ride %d is missing or carries another charge".formatted(stored.id()));
        Map<String, Object> row = jdbc.sql("SELECT stripe_charge_id FROM rides").query().singleRow();
        assertThat(row).containsEntry("stripe_charge_id", "ch_first");
    }

    @Test
    @DisplayName("IT markCharged() when the ride does not exist should throw IllegalStateException")
    void markCharged_whenRideDoesNotExist_shouldThrowIllegalStateException() {
        // when / then
        assertThatThrownBy(() -> tested.markCharged(404L, "ch_123", CHARGED_AT))
                .isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("IT cancel() when the ride belongs to the user and is active should record cancellation")
    void cancel_whenRideBelongsToUserAndIsActive_shouldRecordCancellation() {
        // given
        Ride stored = tested.insertIfAbsent(newRide(KEY)).orElseThrow();
        Instant cancelledAt = Instant.parse("2026-12-07T10:00:00Z");

        // when
        Optional<Ride> cancelled = tested.cancel(stored.id(), userId, cancelledAt);

        // then
        assertThat(cancelled).hasValueSatisfying(ride -> {
            assertThat(ride.id()).isEqualTo(stored.id());
            assertThat(ride.cancelledAt()).isEqualTo(cancelledAt);
            assertThat(ride.isCancelled()).isTrue();
        });
        assertThat(tested.findByIdempotencyKey(KEY)).contains(cancelled.orElseThrow());
    }

    @Test
    @DisplayName("IT cancel() when the ride belongs to another user should return empty")
    void cancel_whenRideBelongsToAnotherUser_shouldReturnEmpty() {
        // given
        Ride stored = tested.insertIfAbsent(newRide(KEY)).orElseThrow();
        Instant cancelledAt = Instant.parse("2026-12-07T10:00:00Z");

        // when
        Optional<Ride> cancelled = tested.cancel(stored.id(), userId + 1, cancelledAt);

        // then
        assertThat(cancelled).isEmpty();
        assertThat(tested.findByIdempotencyKey(KEY)).contains(stored);
    }

    @Test
    @DisplayName("IT cancel() when the ride is already cancelled should return empty and preserve its timestamp")
    void cancel_whenRideIsAlreadyCancelled_shouldReturnEmptyAndPreserveTimestamp() {
        // given
        Ride stored = tested.insertIfAbsent(newRide(KEY)).orElseThrow();
        Instant firstCancellation = Instant.parse("2026-12-07T10:00:00Z");
        tested.cancel(stored.id(), userId, firstCancellation);

        // when
        Optional<Ride> cancelledAgain = tested.cancel(
                stored.id(), userId, firstCancellation.plusSeconds(60)
        );

        // then
        assertThat(cancelledAgain).isEmpty();
        assertThat(tested.findByIdempotencyKey(KEY))
                .hasValueSatisfying(ride -> assertThat(ride.cancelledAt()).isEqualTo(firstCancellation));
    }

    private NewRide newRide(UUID key) {
        return new NewRide(userId, key, ORIGIN, TARGET, 2000L, "usd");
    }
}
