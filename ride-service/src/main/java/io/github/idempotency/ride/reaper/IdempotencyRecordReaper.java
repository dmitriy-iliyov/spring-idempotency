package io.github.idempotency.ride.reaper;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Deletes expired idempotency records on a schedule, a batch at a time so that no single statement holds many rows
 * locked, until a batch comes back short.
 */
@Component
public class IdempotencyRecordReaper {

    static final int BATCH_SIZE = 1000;

    private final IdempotencyRecordRepository repository;
    private final ReaperProperties properties;

    public IdempotencyRecordReaper(IdempotencyRecordRepository repository, ReaperProperties properties) {
        this.repository = Objects.requireNonNull(repository, "repository cannot be null");
        this.properties = Objects.requireNonNull(properties, "repository cannot be null");
    }

    /**
     * @return how many records this run deleted
     */
    @Scheduled(initialDelayString = "${rides.reaper.initial-delay:PT1M}", fixedDelayString = "${rides.reaper.fixed-delay:PT5M}")
    public int reap() {
        int total = 0;
        int deleted;
        do {
            deleted = repository.deleteExpired(properties.batchSize());
            total += deleted;
        } while (deleted == properties.batchSize());
        return total;
    }
}
