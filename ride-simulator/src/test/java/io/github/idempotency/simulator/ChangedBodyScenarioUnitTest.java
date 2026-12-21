package io.github.idempotency.simulator;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.random.RandomGenerator;

import static org.assertj.core.api.Assertions.assertThat;

class ChangedBodyScenarioUnitTest {

    @Test
    @DisplayName("UT runOnce() when called should reuse the key with a changed target and count both answers")
    void runOnce_whenCalled_shouldReuseKeyWithChangedTargetAndCountBothAnswers() {
        // given
        SimulatorProperties properties = new SimulatorProperties(
                "http://localhost:8080", List.of("rider@example.com"), 0.3,
                SimulatorProperties.Scenario.CHANGED_BODY, 5);
        RecordingRideClient client = new RecordingRideClient()
                .answering(new BookingAnswer(201, "{\"id\":7}"))
                .answering(new BookingAnswer(422, "{\"type\":\"idempotency-key-reuse\"}"));
        SimulatorStats stats = new SimulatorStats();
        ChangedBodyScenario tested = new ChangedBodyScenario(client, properties, stats, new MidpointRandom());

        // when
        tested.runOnce();

        // then
        assertThat(client.attempts()).hasSize(2);
        RecordingRideClient.Attempt first = client.attempts().get(0);
        RecordingRideClient.Attempt changed = client.attempts().get(1);
        assertThat(first.idempotencyKey()).isEqualTo(changed.idempotencyKey());
        assertThat(first.rider()).isEqualTo(changed.rider());
        assertThat(first.body()).isNotEqualTo(changed.body());
        assertThat(first.body()).contains("\"target\"");
        assertThat(changed.body()).contains("\"target\"");
        assertThat(stats.bookings()).isEqualTo(1);
        assertThat(stats.attempts()).isEqualTo(2);
        assertThat(stats.definitiveAnswers(201)).isEqualTo(1);
        assertThat(stats.definitiveAnswers(422)).isEqualTo(1);
        assertThat(stats.summary()).contains("201 x 1, 422 x 1");
    }

    private static final class MidpointRandom implements RandomGenerator {
        @Override
        public long nextLong() {
            return 0L;
        }

        @Override
        public int nextInt(int bound) {
            return 0;
        }

        @Override
        public double nextDouble(double origin, double bound) {
            return (origin + bound) / 2;
        }
    }
}
