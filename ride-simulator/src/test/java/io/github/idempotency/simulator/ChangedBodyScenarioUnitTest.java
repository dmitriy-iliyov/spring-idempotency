package io.github.idempotency.simulator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.random.RandomGenerator;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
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
                .answering(new BookingAnswer(422, "{\"type\":\"https://idempify.io/errors/idempotency-key-reuse\"}"));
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

    @Test
    @DisplayName("UT runOnce() with a German locale should produce JSON coordinates")
    void runOnce_whenLocaleIsGerman_shouldProduceJsonCoordinates() throws Exception {
        // given
        Locale previous = Locale.getDefault();
        RecordingRideClient client = new RecordingRideClient()
                .answering(new BookingAnswer(201, "{}"))
                .answering(new BookingAnswer(422, "{}"));
        ChangedBodyScenario tested = new ChangedBodyScenario(
                client, properties(), new SimulatorStats(), new IncreasingRandom());

        try {
            // when
            Locale.setDefault(Locale.GERMANY);
            tested.runOnce();

            // then
            ObjectMapper json = new ObjectMapper();
            for (RecordingRideClient.Attempt attempt : client.attempts()) {
                JsonNode body = json.readTree(attempt.body());
                assertThat(body.path("origin").path("lat").isNumber()).isTrue();
                assertThat(body.path("origin").path("lon").isNumber()).isTrue();
                assertThat(body.path("target").path("lat").isNumber()).isTrue();
                assertThat(body.path("target").path("lon").isNumber()).isTrue();
            }
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    @DisplayName("UT runOnce() when the first booking is pending should retry before changing the body")
    void runOnce_whenFirstBookingIsPending_shouldRetryBeforeChangingBody() {
        // given
        RecordingRideClient client = new RecordingRideClient()
                .answering(new BookingAnswer(409, "{}"))
                .answering(new BookingAnswer(503, "{}"))
                .answering(new BookingAnswer(201, "{}"))
                .answering(new BookingAnswer(422, "{\"type\":\"https://idempify.io/errors/idempotency-key-reuse\"}"));
        SimulatorStats stats = new SimulatorStats();
        List<java.time.Duration> delays = new ArrayList<>();
        ChangedBodyScenario tested = new ChangedBodyScenario(client, properties(), stats, new MidpointRandom(),
                delays::add);

        // when
        tested.runOnce();

        // then
        List<RecordingRideClient.Attempt> attempts = client.attempts();
        assertThat(attempts).hasSize(4);
        assertThat(attempts.get(0).body()).isEqualTo(attempts.get(1).body()).isEqualTo(attempts.get(2).body());
        assertThat(attempts.get(3).body()).isNotEqualTo(attempts.get(0).body());
        assertThat(attempts).extracting(RecordingRideClient.Attempt::idempotencyKey).containsOnly(
                attempts.get(0).idempotencyKey());
        assertThat(delays).hasSize(2);
        assertThat(stats.attempts()).isEqualTo(4);
        assertThat(stats.definitiveAnswers(409)).isZero();
        assertThat(stats.definitiveAnswers(503)).isZero();
        assertThat(stats.definitiveAnswers(201)).isEqualTo(1);
        assertThat(stats.definitiveAnswers(422)).isEqualTo(1);
    }

    @Test
    @DisplayName("UT runOnce() when the first answer is not created should skip the changed body")
    void runOnce_whenFirstAnswerIsNotCreated_shouldSkipChangedBody(CapturedOutput output) {
        // given
        RecordingRideClient client = new RecordingRideClient().answering(new BookingAnswer(402, "{}"));
        SimulatorStats stats = new SimulatorStats();
        ChangedBodyScenario tested = new ChangedBodyScenario(client, properties(), stats, new MidpointRandom());

        // when
        tested.runOnce();

        // then
        assertThat(client.attempts()).hasSize(1);
        assertThat(stats.definitiveAnswers(402)).isEqualTo(1);
        assertThat(output).contains("unexpected first answer 402");
    }

    @Test
    @DisplayName("UT runOnce() when retries are exhausted should skip the changed body")
    void runOnce_whenRetriesAreExhausted_shouldSkipChangedBody() {
        // given
        RecordingRideClient client = new RecordingRideClient();
        SimulatorStats stats = new SimulatorStats();
        ChangedBodyScenario tested = new ChangedBodyScenario(client, properties(), stats, new MidpointRandom(),
                ignored -> { });

        // when
        tested.runOnce();

        // then
        assertThat(client.attempts()).hasSize(RideSimulator.MAX_ATTEMPTS);
        assertThat(stats.noDefinitiveAnswer()).isEqualTo(1);
        assertThat(stats.definitiveAnswers(409)).isZero();
    }

    @Test
    @DisplayName("UT runOnce() when refusal has the wrong type should log an unexpected answer")
    void runOnce_whenRefusalHasWrongType_shouldLogUnexpectedAnswer(CapturedOutput output) {
        // given
        RecordingRideClient client = new RecordingRideClient()
                .answering(new BookingAnswer(201, "{}"))
                .answering(new BookingAnswer(422, "{\"type\":\"other\"}"));
        ChangedBodyScenario tested = new ChangedBodyScenario(
                client, properties(), new SimulatorStats(), new MidpointRandom());

        // when
        tested.runOnce();

        // then
        assertThat(output).contains("unexpected changed-target answer 422");
    }

    private static SimulatorProperties properties() {
        return new SimulatorProperties("http://localhost:8080", List.of("rider@example.com"), 0.3,
                SimulatorProperties.Scenario.CHANGED_BODY, 5);
    }

    @Test
    @DisplayName("UT runOnce() when generated targets differ should keep the generated changed target")
    void runOnce_whenGeneratedTargetsDiffer_shouldKeepGeneratedChangedTarget() {
        // given
        SimulatorProperties properties = new SimulatorProperties(
                "http://localhost:8080", List.of("rider@example.com"), 0.3,
                SimulatorProperties.Scenario.CHANGED_BODY, 5);
        RecordingRideClient client = new RecordingRideClient()
                .answering(new BookingAnswer(201, "{}"))
                .answering(new BookingAnswer(422, "{}"));
        ChangedBodyScenario tested = new ChangedBodyScenario(
                client, properties, new SimulatorStats(), new IncreasingRandom());

        // when
        tested.runOnce();

        // then
        String firstTarget = target(client.attempts().get(0).body());
        String changedTarget = target(client.attempts().get(1).body());
        assertThat(firstTarget).isNotEqualTo(changedTarget);
        assertThat(client.attempts()).hasSize(2);
    }

    private static String target(String body) {
        int start = body.indexOf("\"target\": ") + "\"target\": ".length();
        int end = body.indexOf('}', start) + 1;
        return body.substring(start, end);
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

    private static final class IncreasingRandom implements RandomGenerator {
        private int draw;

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
            draw++;
            return origin + (bound - origin) * draw / 100.0;
        }
    }
}
