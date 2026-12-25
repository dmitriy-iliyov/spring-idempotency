package io.github.idempotency.simulator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.random.RandomGenerator;

/** Demonstrates that reusing a completed booking key with a different body is refused. */
@Component
public class ChangedBodyScenario {

    private static final Logger log = LoggerFactory.getLogger(ChangedBodyScenario.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String KEY_REUSE_TYPE = "https://idempify.io/errors/idempotency-key-reuse";

    private final RideClient client;
    private final SimulatorProperties properties;
    private final SimulatorStats stats;
    private final RandomGenerator random;
    private final RideSimulator.Sleeper sleeper;

    @Autowired
    public ChangedBodyScenario(RideClient client, SimulatorProperties properties, SimulatorStats stats) {
        this(client, properties, stats, RandomGenerator.getDefault(), RideSimulator.Sleeper.THREAD);
    }

    ChangedBodyScenario(RideClient client,
                        SimulatorProperties properties,
                        SimulatorStats stats,
                        RandomGenerator random) {
        this(client, properties, stats, random, RideSimulator.Sleeper.THREAD);
    }

    ChangedBodyScenario(RideClient client,
                        SimulatorProperties properties,
                        SimulatorStats stats,
                        RandomGenerator random,
                        RideSimulator.Sleeper sleeper) {
        this.client = Objects.requireNonNull(client, "client cannot be null");
        this.properties = Objects.requireNonNull(properties, "properties cannot be null");
        this.stats = Objects.requireNonNull(stats, "stats cannot be null");
        this.random = Objects.requireNonNull(random, "random cannot be null");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper cannot be null");
    }

    /** Sends two requests with one key and different targets, then records both definitive answers. */
    public void runOnce() {
        stats.recordBooking();
        String rider = RideSimulator.randomRider(properties, random);
        UUID key = UUID.randomUUID();
        String origin = point();
        String target = point();
        String changedTarget = String.format(Locale.ROOT, "{\"lat\": %.7f, \"lon\": %.7f}",
                random.nextDouble(-60, 60), random.nextDouble(-180, 180));
        if (target.equals(changedTarget)) {
            changedTarget = "{\"lat\": 0.0000001, \"lon\": 0.0000000}";
        }
        String firstBody = "{\"origin\": %s, \"target\": %s}".formatted(origin, target);
        String changedBody = "{\"origin\": %s, \"target\": %s}".formatted(origin, changedTarget);

        Optional<BookingAnswer> firstAnswer = bookWithRetries(rider, key, firstBody);
        if (firstAnswer.isEmpty()) {
            log.warn("Changed-body booking {} for {} got no final first answer", key, rider);
            return;
        }
        BookingAnswer first = firstAnswer.get();
        log.info("Changed-body booking {} for {} first answer {}: {}", key, rider, first.status(), first.body());
        if (first.status() != 201) {
            log.warn("Changed-body booking {} for {} got an unexpected first answer {}: {}",
                    key, rider, first.status(), first.body());
            return;
        }

        Optional<BookingAnswer> changedAnswer = bookWithRetries(rider, key, changedBody);
        if (changedAnswer.isEmpty()) {
            log.warn("Changed-body booking {} for {} got no final changed-target answer", key, rider);
            return;
        }
        BookingAnswer changed = changedAnswer.get();
        if (changed.status() == 422 && isKeyReuse(changed.body())) {
            log.info("Changed-body booking {} for {} refused the changed target: {}", key, rider, changed.body());
        } else {
            log.warn("Changed-body booking {} for {} got an unexpected changed-target answer {}: {}",
                    key, rider, changed.status(), changed.body());
        }
    }

    private Optional<BookingAnswer> bookWithRetries(String rider, UUID key, String body) {
        Duration backoff = RideSimulator.FIRST_BACKOFF;
        for (int attempt = 1; attempt <= RideSimulator.MAX_ATTEMPTS; attempt++) {
            stats.recordAttempt();
            BookingAnswer answer = client.book(rider, key, body);
            if (answer.status() != 409 && answer.status() != 503) {
                stats.recordDefinitiveAnswer(answer.status());
                return Optional.of(answer);
            }
            log.info("Changed-body booking {} for {} attempt {} got {}", key, rider, attempt, answer.status());
            if (attempt < RideSimulator.MAX_ATTEMPTS) {
                sleeper.sleep(backoff);
                backoff = backoff.multipliedBy(2);
            }
        }
        stats.recordNoDefinitiveAnswer();
        return Optional.empty();
    }

    private boolean isKeyReuse(String body) {
        if (body == null || body.isBlank()) {
            return false;
        }
        try {
            JsonNode problem = JSON.readTree(body);
            return problem != null && KEY_REUSE_TYPE.equals(problem.path("type").asText());
        } catch (JsonProcessingException e) {
            return false;
        }
    }

    private String point() {
        return String.format(Locale.ROOT, "{\"lat\": %.7f, \"lon\": %.7f}",
                random.nextDouble(-60, 60), random.nextDouble(-180, 180));
    }
}
