package io.github.idempotency.simulator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.UUID;
import java.util.random.RandomGenerator;

/** Demonstrates that reusing a completed booking key with a different body is refused. */
@Component
public class ChangedBodyScenario {

    private static final Logger log = LoggerFactory.getLogger(ChangedBodyScenario.class);

    private final RideClient client;
    private final SimulatorProperties properties;
    private final SimulatorStats stats;
    private final RandomGenerator random;

    @Autowired
    public ChangedBodyScenario(RideClient client, SimulatorProperties properties, SimulatorStats stats) {
        this(client, properties, stats, RandomGenerator.getDefault());
    }

    ChangedBodyScenario(RideClient client,
                        SimulatorProperties properties,
                        SimulatorStats stats,
                        RandomGenerator random) {
        this.client = Objects.requireNonNull(client, "client cannot be null");
        this.properties = Objects.requireNonNull(properties, "properties cannot be null");
        this.stats = Objects.requireNonNull(stats, "stats cannot be null");
        this.random = Objects.requireNonNull(random, "random cannot be null");
    }

    /** Sends two requests with one key and different targets, then records both definitive answers. */
    public void runOnce() {
        stats.recordBooking();
        String rider = RideSimulator.randomRider(properties, random);
        UUID key = UUID.randomUUID();
        String origin = point();
        String target = point();
        String changedTarget = "{\"lat\": %.7f, \"lon\": %.7f}".formatted(
                random.nextDouble(-60, 60), random.nextDouble(-180, 180));
        if (target.equals(changedTarget)) {
            changedTarget = "{\"lat\": 0.0000001, \"lon\": 0.0000000}";
        }
        String firstBody = "{\"origin\": %s, \"target\": %s}".formatted(origin, target);
        String changedBody = "{\"origin\": %s, \"target\": %s}".formatted(origin, changedTarget);

        stats.recordAttempt();
        BookingAnswer first = client.book(rider, key, firstBody);
        stats.recordDefinitiveAnswer(first.status());
        log.info("Changed-body booking {} for {} first answer {}: {}", key, rider, first.status(), first.body());

        stats.recordAttempt();
        BookingAnswer changed = client.book(rider, key, changedBody);
        stats.recordDefinitiveAnswer(changed.status());
        log.info("Changed-body booking {} for {} changed-target answer {}: {}",
                key, rider, changed.status(), changed.body());
    }

    private String point() {
        return "{\"lat\": %.7f, \"lon\": %.7f}".formatted(
                random.nextDouble(-60, 60), random.nextDouble(-180, 180));
    }
}
