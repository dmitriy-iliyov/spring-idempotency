package io.github.idempotency.simulator;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SimulatorRunnerUnitTest {

    @Test
    @Timeout(10)
    @DisplayName("UT run() when scenario is lost-answer should keep booking until its thread is interrupted")
    void run_whenScenarioIsLostAnswer_shouldKeepBookingUntilThreadIsInterrupted() {
        // given
        SimulatorProperties properties = properties(SimulatorProperties.Scenario.LOST_ANSWER);
        CountingSimulator simulator = new CountingSimulator(properties, 3);
        CountingBurst burst = new CountingBurst(properties, 3);
        SimulatorRunner tested = new SimulatorRunner(simulator, burst, new ChangedBodyScenario(
                new RecordingRideClient(), properties, new SimulatorStats()), properties);

        // when / then
        assertThatThrownBy(tested::run).isInstanceOf(InterruptedException.class);
        assertThat(simulator.bookings()).isEqualTo(3);
        assertThat(burst.bursts()).isZero();
        assertThat(Thread.interrupted()).isFalse();
    }

    @Test
    @Timeout(10)
    @DisplayName("UT run() when scenario is concurrent-duplicates should keep bursting until its thread is interrupted")
    void run_whenScenarioIsConcurrentDuplicates_shouldKeepBurstingUntilThreadIsInterrupted() {
        // given
        SimulatorProperties properties = properties(SimulatorProperties.Scenario.CONCURRENT_DUPLICATES);
        CountingSimulator simulator = new CountingSimulator(properties, 3);
        CountingBurst burst = new CountingBurst(properties, 3);
        SimulatorRunner tested = new SimulatorRunner(simulator, burst, new ChangedBodyScenario(
                new RecordingRideClient(), properties, new SimulatorStats()), properties);

        // when / then
        assertThatThrownBy(tested::run).isInstanceOf(InterruptedException.class);
        assertThat(burst.bursts()).isEqualTo(3);
        assertThat(simulator.bookings()).isZero();
        assertThat(Thread.interrupted()).isFalse();
    }

    @Test
    @Timeout(10)
    @DisplayName("UT run() when scenario is changed-body should keep reusing keys until its thread is interrupted")
    void run_whenScenarioIsChangedBody_shouldRunChangedBodyScenarioUntilThreadIsInterrupted() {
        // given
        SimulatorProperties properties = properties(SimulatorProperties.Scenario.CHANGED_BODY);
        CountingSimulator simulator = new CountingSimulator(properties, 3);
        CountingBurst burst = new CountingBurst(properties, 3);
        CountingChangedBodyScenario changedBodyScenario = new CountingChangedBodyScenario(properties, 3);
        SimulatorRunner tested = new SimulatorRunner(simulator, burst, changedBodyScenario, properties);

        // when / then
        assertThatThrownBy(tested::run).isInstanceOf(InterruptedException.class);
        assertThat(changedBodyScenario.runs()).isEqualTo(3);
        assertThat(simulator.bookings()).isZero();
        assertThat(burst.bursts()).isZero();
        assertThat(Thread.interrupted()).isFalse();
    }

    private static SimulatorProperties properties(SimulatorProperties.Scenario scenario) {
        return new SimulatorProperties(
                "http://localhost:8080",
                List.of("a@example.com"),
                0.3,
                scenario,
                5
        );
    }

    /**
     * Books nothing; interrupts its own thread on the booking it is told to, as a stop signal would.
     */
    private static final class CountingSimulator extends RideSimulator {

        private final int interruptOn;
        private final AtomicInteger bookings = new AtomicInteger();

        private CountingSimulator(SimulatorProperties properties, int interruptOn) {
            super(new RecordingRideClient(), properties, new SimulatorStats());
            this.interruptOn = interruptOn;
        }

        int bookings() {
            return bookings.get();
        }

        @Override
        public Optional<BookingAnswer> bookOnce() {
            if (bookings.incrementAndGet() == interruptOn) {
                Thread.currentThread().interrupt();
            }
            return Optional.empty();
        }
    }

    /**
     * Fires nothing; interrupts its own thread on the burst it is told to, as a stop signal would.
     */
    private static final class CountingBurst extends DuplicateBurst {

        private final int interruptOn;
        private final AtomicInteger bursts = new AtomicInteger();

        private CountingBurst(SimulatorProperties properties, int interruptOn) {
            super(new RecordingRideClient(), properties, new SimulatorStats());
            this.interruptOn = interruptOn;
        }

        int bursts() {
            return bursts.get();
        }

        @Override
        public BurstOutcome burstOnce() {
            if (bursts.incrementAndGet() == interruptOn) {
                Thread.currentThread().interrupt();
            }
            return new BurstOutcome(UUID.randomUUID(), 1, 0, 4, true, 0);
        }
    }

    /** Runs no requests; interrupts its own thread on the configured invocation. */
    private static final class CountingChangedBodyScenario extends ChangedBodyScenario {

        private final int interruptOn;
        private final AtomicInteger runs = new AtomicInteger();

        private CountingChangedBodyScenario(SimulatorProperties properties, int interruptOn) {
            super(new RecordingRideClient(), properties, new SimulatorStats());
            this.interruptOn = interruptOn;
        }

        int runs() {
            return runs.get();
        }

        @Override
        public void runOnce() {
            if (runs.incrementAndGet() == interruptOn) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
