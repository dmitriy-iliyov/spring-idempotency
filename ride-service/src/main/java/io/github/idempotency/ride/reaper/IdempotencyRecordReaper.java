package io.github.idempotency.ride.reaper;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.spi.LoggingEventBuilder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;

/**
 * Deletes expired idempotency records, and records left in process by an operation that never completed, on a
 * schedule, a batch at a time so that no single statement holds many rows locked, until a batch comes back short.
 */
@Component
public class IdempotencyRecordReaper {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyRecordReaper.class);

    static final int BATCH_SIZE = 1000;

    /**
     * How long a record may stay in process before it counts as left behind. A booking is bounded by the
     * {@code ChargeLock} lease of a few minutes, verified at start-up, so this leaves a client retrying with backoff
     * all the room it needs.
     */
    static final Duration STUCK_AFTER = Duration.ofMinutes(60);

    private final IdempotencyRecordRepository repository;
    private final ReaperProperties properties;
    private final Counter expiredCounter;
    private final Counter stuckCounter;

    public IdempotencyRecordReaper(
            IdempotencyRecordRepository repository,
            ReaperProperties properties,
            MeterRegistry registry) {
        this.repository = Objects.requireNonNull(repository, "repository cannot be null");
        this.properties = Objects.requireNonNull(properties, "properties cannot be null");
        Objects.requireNonNull(registry, "registry cannot be null");
        this.expiredCounter = Counter.builder("rides.reaper.deleted")
                .description("Idempotency records deleted by the reaper")
                .tags("reason", "expired")
                .register(registry);
        this.stuckCounter = Counter.builder("rides.reaper.deleted")
                .description("Idempotency records deleted by the reaper")
                .tags("reason", "stuck")
                .register(registry);
    }

    /**
     * Deleting a record left in process is safe: a retry under its key is then a first attempt, finds its ride by the
     * key, and Stripe answers the same key with the same charge.
     * Each successful batch is counted by deletion reason, including batches completed before a later failure.
     *
     * @return how many records this run deleted
     */
    @Scheduled(initialDelayString = "${rides.reaper.initial-delay:PT1M}", fixedDelayString = "${rides.reaper.fixed-delay:PT5M}")
    public int reap() {
        long start = System.nanoTime();
        int batchSize = properties.batchSize();
        int expired = inBatches(() -> repository.deleteExpired(batchSize), batchSize, expiredCounter);
        int stuck = inBatches(() -> repository.deleteStuckInProcess(STUCK_AFTER, batchSize), batchSize, stuckCounter);
        logRun(expired, stuck, Duration.ofNanos(System.nanoTime() - start));
        return expired + stuck;
    }

    /**
     * One line per run, so that "is the reaper running, and did it delete anything" is answered from the log. An idle
     * run is logged at {@code DEBUG}: the schedule fires every few minutes and a service that has nothing to delete
     * should not fill the log with it.
     */
    private static void logRun(int expired, int stuck, Duration took) {
        LoggingEventBuilder line = expired + stuck > 0 ? log.atInfo() : log.atDebug();
        line.addKeyValue("expired", expired)
                .addKeyValue("stuck", stuck)
                .addKeyValue("duration_ms", took.toMillis())
                .log("Reaper run finished");
    }

    private static int inBatches(IntSupplier sweep, int batchSize, Counter counter) {
        int total = 0;
        int deleted;
        do {
            deleted = sweep.getAsInt();
            if (deleted > 0) {
                counter.increment(deleted);
            }
            total += deleted;
        } while (deleted == batchSize);
        return total;
    }
}
