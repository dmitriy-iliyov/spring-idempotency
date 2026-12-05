package io.github.idempotency.ride.reaper;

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

    static final int BATCH_SIZE = 1000;

    /**
     * How long a record may stay in process before it counts as left behind. A booking is bounded by the
     * {@code ChargeLock} lease of a few minutes, verified at start-up, so this leaves a client retrying with backoff
     * all the room it needs.
     */
    static final Duration STUCK_AFTER = Duration.ofMinutes(60);

    private final IdempotencyRecordRepository repository;
    private final ReaperProperties properties;

    public IdempotencyRecordReaper(IdempotencyRecordRepository repository, ReaperProperties properties) {
        this.repository = Objects.requireNonNull(repository, "repository cannot be null");
        this.properties = Objects.requireNonNull(properties, "repository cannot be null");
    }

    /**
     * Deleting a record left in process is safe: a retry under its key is then a first attempt, finds its ride by the
     * key, and Stripe answers the same key with the same charge.
     *
     * @return how many records this run deleted
     */
    @Scheduled(initialDelayString = "${rides.reaper.initial-delay:PT1M}", fixedDelayString = "${rides.reaper.fixed-delay:PT5M}")
    public int reap() {
        int batchSize = properties.batchSize();
        return inBatches(() -> repository.deleteExpired(batchSize), batchSize)
                + inBatches(() -> repository.deleteStuckInProcess(STUCK_AFTER, batchSize), batchSize);
    }

    private static int inBatches(IntSupplier sweep, int batchSize) {
        int total = 0;
        int deleted;
        do {
            deleted = sweep.getAsInt();
            total += deleted;
        } while (deleted == batchSize);
        return total;
    }
}
