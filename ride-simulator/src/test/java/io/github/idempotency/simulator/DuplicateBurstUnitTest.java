package io.github.idempotency.simulator;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.UncheckedIOException;
import java.io.IOException;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static io.github.idempotency.simulator.RideSimulator.FIRST_BACKOFF;
import static io.github.idempotency.simulator.RideSimulator.MAX_ATTEMPTS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class DuplicateBurstUnitTest {

    private static final SimulatorProperties PROPERTIES = new SimulatorProperties(
            "http://localhost:8080",
            List.of("first@example.com", "second@example.com"),
            0.3,
            SimulatorProperties.Scenario.CONCURRENT_DUPLICATES,
            5
    );
    private static final BookingAnswer BOOKED =
            new BookingAnswer(201, "{\"id\":7,\"stripeChargeId\":\"ch_1\"}");
    private static final BookingAnswer OTHER_BOOKED =
            new BookingAnswer(201, "{\"id\":8,\"stripeChargeId\":\"ch_2\"}");
    private static final BookingAnswer IN_PROCESS = new BookingAnswer(409, "{}");

    private final List<Duration> pauses = Collections.synchronizedList(new ArrayList<>());
    private final SimulatorStats stats = new SimulatorStats();

    @Test
    @Timeout(10)
    @DisplayName("UT burstOnce() when called should send all copies concurrently under one rider, key and body")
    void burstOnce_whenCalled_shouldSendAllCopiesConcurrentlyUnderOneRiderKeyAndBody() {
        // given
        BarrierRideClient client = new BarrierRideClient(PROPERTIES.duplicates(), BOOKED);
        DuplicateBurst tested = burst(client, PROPERTIES);

        // when
        DuplicateBurst.BurstOutcome outcome = tested.burstOnce();

        // then
        assertThat(outcome.booked()).isEqualTo(1);
        assertThat(outcome.refusedInFlight()).isZero();
        assertThat(outcome.replayed()).isEqualTo(PROPERTIES.duplicates() - 1);
        assertThat(outcome.consistent201Bodies()).isTrue();
        assertThat(outcome.unanswered()).isZero();
        assertThat(client.attempts()).hasSize(PROPERTIES.duplicates());
        RecordingRideClient.Attempt first = client.attempts().getFirst();
        assertThat(first.rider()).isEqualTo("second@example.com");
        assertThat(first.body()).contains("\"origin\"").contains("\"target\"");
        for (RecordingRideClient.Attempt attempt : client.attempts()) {
            assertThat(attempt.hungUp()).isFalse();
            assertThat(attempt.rider()).isEqualTo(first.rider());
            assertThat(attempt.idempotencyKey()).isEqualTo(first.idempotencyKey());
            assertThat(attempt.body()).isEqualTo(first.body());
        }
        assertThat(stats.bookings()).isEqualTo(1);
        assertThat(stats.attempts()).isEqualTo(PROPERTIES.duplicates());
        assertThat(stats.definitiveAnswers(201)).isEqualTo(1);
    }

    @Test
    @Timeout(10)
    @DisplayName("UT burstOnce() when copies meet in flight should retry 409s with backoff and log one summary line")
    void burstOnce_whenCopiesMeetInFlight_shouldRetry409sWithBackoffAndLogSummary(CapturedOutput output) {
        // given
        CountDownLatch firstWave = new CountDownLatch(PROPERTIES.duplicates());
        AtomicInteger arrival = new AtomicInteger();
        ConcurrentHashMap<Long, Integer> callsByThread = new ConcurrentHashMap<>();
        RecordingRideClient client = new RecordingRideClient() {
            @Override
            public BookingAnswer book(String rider, UUID idempotencyKey, String body) {
                int call = callsByThread.merge(Thread.currentThread().threadId(), 1, Integer::sum);
                BookingAnswer answer;
                if (call == 1) {
                    int index = arrival.getAndIncrement();
                    firstWave.countDown();
                    try {
                        assertThat(firstWave.await(5, TimeUnit.SECONDS)).as("all copies arrived").isTrue();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(e);
                    }
                    answer = (index >= 1 && index <= 3) ? IN_PROCESS : BOOKED;
                } else {
                    answer = BOOKED;
                }
                recordBookAttempt(rider, idempotencyKey, body);
                return answer;
            }
        };
        DuplicateBurst tested = burst(client, PROPERTIES);

        // when
        DuplicateBurst.BurstOutcome outcome = tested.burstOnce();

        // then
        assertThat(outcome.booked()).isEqualTo(1);
        assertThat(outcome.refusedInFlight()).isEqualTo(3);
        assertThat(outcome.replayed()).isEqualTo(1);
        assertThat(outcome.consistent201Bodies()).isTrue();
        assertThat(outcome.unanswered()).isZero();
        assertThat(client.attempts()).hasSize(8);
        assertThat(pauses).containsExactly(FIRST_BACKOFF, FIRST_BACKOFF, FIRST_BACKOFF);
        assertThat(stats.bookings()).isEqualTo(1);
        assertThat(stats.attempts()).isEqualTo(8);
        assertThat(stats.definitiveAnswers(201)).isEqualTo(1);
        assertThat(output.getOut())
                .contains("Burst %s: 1 booked, 3 refused in flight, 1 replayed".formatted(outcome.key()))
                .doesNotContain("WARN");
    }

    @Test
    @Timeout(10)
    @DisplayName("UT burstOnce() when two 201 bodies differ should report inconsistency and warn naming the key")
    void burstOnce_whenTwo201BodiesDiffer_shouldReportAndWarnNamingKey(CapturedOutput output) {
        // given
        SimulatorProperties twoCopies = propertiesWithDuplicates(2);
        RecordingRideClient client = new RecordingRideClient()
                .answering(BOOKED)
                .answering(OTHER_BOOKED);
        DuplicateBurst tested = burst(client, twoCopies);

        // when
        DuplicateBurst.BurstOutcome outcome = tested.burstOnce();

        // then
        assertThat(outcome.consistent201Bodies()).isFalse();
        assertThat(output.getOut())
                .contains("WARN")
                .contains(outcome.key().toString());
    }

    @Test
    @Timeout(10)
    @DisplayName("UT burstOnce() when a 409 never becomes definitive should give up after max attempts and warn")
    void burstOnce_when409NeverBecomesDefinitive_shouldGiveUpAfterMaxAttemptsAndWarn(CapturedOutput output) {
        // given
        SimulatorProperties twoCopies = propertiesWithDuplicates(2);
        RecordingRideClient client = new RecordingRideClient().answering(BOOKED);
        DuplicateBurst tested = burst(client, twoCopies);

        // when
        DuplicateBurst.BurstOutcome outcome = tested.burstOnce();

        // then
        assertThat(outcome.booked()).isEqualTo(1);
        assertThat(outcome.refusedInFlight()).isEqualTo(1);
        assertThat(outcome.unanswered()).isEqualTo(1);
        assertThat(client.attempts()).hasSize(1 + MAX_ATTEMPTS);
        assertThat(pauses).hasSize(MAX_ATTEMPTS).last().isEqualTo(Duration.ofMillis(200L << (MAX_ATTEMPTS - 1)));
        assertThat(output.getOut())
                .contains("WARN")
                .contains(outcome.key().toString());
    }

    @Test
    @Timeout(10)
    @DisplayName("UT burstOnce() when copies answer with a non-201 definitive status should record status and warn")
    void burstOnce_whenAnswerIsNon201Definitive_shouldRecordStatusAndWarn(CapturedOutput output) {
        // given
        BookingAnswer declined = new BookingAnswer(402, "{\"type\":\"payment-declined\"}");
        SimulatorProperties twoCopies = propertiesWithDuplicates(2);
        RecordingRideClient client = new RecordingRideClient()
                .answering(declined)
                .answering(declined);
        DuplicateBurst tested = burst(client, twoCopies);

        // when
        DuplicateBurst.BurstOutcome outcome = tested.burstOnce();

        // then
        assertThat(outcome.booked()).isZero();
        assertThat(outcome.refusedInFlight()).isZero();
        assertThat(outcome.replayed()).isZero();
        assertThat(stats.definitiveAnswers(402)).isEqualTo(1);
        assertThat(output.getOut())
                .contains("WARN")
                .contains("402")
                .contains(outcome.key().toString());
    }

    @Test
    @Timeout(10)
    @DisplayName("UT burstOnce() when finished or failed should close its thread pool")
    void burstOnce_whenFinishedOrFailed_shouldCloseThreadPool() {
        // given
        AtomicReference<ExecutorService> createdPool = new AtomicReference<>();
        RecordingRideClient okClient = new RecordingRideClient()
                .answering(BOOKED)
                .answering(BOOKED);
        SimulatorProperties twoCopies = propertiesWithDuplicates(2);
        DuplicateBurst okTested = new DuplicateBurst(
                okClient,
                twoCopies,
                stats,
                new ScriptedRandom(0, 0.0),
                pauses::add,
                copies -> {
                    ExecutorService pool = Executors.newFixedThreadPool(copies);
                    createdPool.set(pool);
                    return pool;
                }
        );

        // when
        okTested.burstOnce();

        // then
        assertThat(createdPool.get().isShutdown()).isTrue();
        assertThat(createdPool.get().isTerminated()).isTrue();

        // given: failure inside a copy task
        AtomicReference<ExecutorService> failedPool = new AtomicReference<>();
        RideClient failingClient = new RideClient(twoCopies) {
            @Override
            public BookingAnswer book(String rider, UUID idempotencyKey, String body) {
                throw new UncheckedIOException(new IOException("connection refused"));
            }
        };
        DuplicateBurst failingTested = new DuplicateBurst(
                failingClient,
                twoCopies,
                stats,
                new ScriptedRandom(0, 0.0),
                pauses::add,
                copies -> {
                    ExecutorService pool = Executors.newFixedThreadPool(copies);
                    failedPool.set(pool);
                    return pool;
                }
        );

        // when / then
        assertThatThrownBy(failingTested::burstOnce).isInstanceOf(UncheckedIOException.class);
        assertThat(failedPool.get().isShutdown()).isTrue();
        assertThat(failedPool.get().isTerminated()).isTrue();
    }

    @Test
    @DisplayName("UT constructor when any dependency is null should throw NullPointerException")
    void constructor_whenDependencyIsNull_shouldThrowNullPointerException() {
        RecordingRideClient client = new RecordingRideClient();
        ScriptedRandom random = new ScriptedRandom(0, 0.0);

        assertThatThrownBy(() -> new DuplicateBurst(null, PROPERTIES, stats))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("client cannot be null");
        assertThatThrownBy(() -> new DuplicateBurst(client, null, stats))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("properties cannot be null");
        assertThatThrownBy(() -> new DuplicateBurst(client, PROPERTIES, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("stats cannot be null");
        assertThatThrownBy(() -> new DuplicateBurst(client, PROPERTIES, stats, null, pauses::add,
                Executors::newFixedThreadPool))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("random cannot be null");
        assertThatThrownBy(() -> new DuplicateBurst(client, PROPERTIES, stats, random, null,
                Executors::newFixedThreadPool))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("sleeper cannot be null");
        assertThatThrownBy(() -> new DuplicateBurst(client, PROPERTIES, stats, random, pauses::add, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("poolFactory cannot be null");
    }

    private DuplicateBurst burst(RideClient client, SimulatorProperties properties) {
        return new DuplicateBurst(
                client,
                properties,
                stats,
                new ScriptedRandom(1, 0.0),
                pauses::add,
                Executors::newFixedThreadPool
        );
    }

    private static SimulatorProperties propertiesWithDuplicates(int duplicates) {
        return new SimulatorProperties(
                PROPERTIES.baseUrl(),
                PROPERTIES.riders(),
                PROPERTIES.failureRate(),
                PROPERTIES.scenario(),
                duplicates
        );
    }

    /**
     * Holds every concurrent caller at an arrival barrier inside {@link #book} so the test proves all N copies are
     * genuinely executing in parallel before any answer returns.
     */
    private static final class BarrierRideClient extends RecordingRideClient {

        private final CountDownLatch arrived;
        private final BookingAnswer answer;

        private BarrierRideClient(int copies, BookingAnswer answer) {
            this.arrived = new CountDownLatch(copies);
            this.answer = answer;
        }

        @Override
        public BookingAnswer book(String rider, UUID idempotencyKey, String body) {
            arrived.countDown();
            try {
                assertThat(arrived.await(5, TimeUnit.SECONDS)).as("all copies arrived concurrently").isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            recordBookAttempt(rider, idempotencyKey, body);
            return answer;
        }
    }
}
