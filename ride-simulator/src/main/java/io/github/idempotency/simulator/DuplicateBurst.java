package io.github.idempotency.simulator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import java.util.random.RandomGenerator;

import static io.github.idempotency.simulator.RideSimulator.FIRST_BACKOFF;
import static io.github.idempotency.simulator.RideSimulator.MAX_ATTEMPTS;

/**
 * Fires {@code simulator.duplicates} copies of one booking at once under a single Idempotency-Key so they contend on
 * ride-service in flight, retries any {@code 409} answers under that key, and checks that every {@code 201} answer
 * carries the same body.
 */
@Component
public class DuplicateBurst {

    private static final Logger log = LoggerFactory.getLogger(DuplicateBurst.class);
    private static final Duration GATE_TIMEOUT = Duration.ofSeconds(30);

    private final RideClient client;
    private final SimulatorProperties properties;
    private final SimulatorStats stats;
    private final RandomGenerator random;
    private final RideSimulator.Sleeper sleeper;
    private final IntFunction<ExecutorService> poolFactory;

    @Autowired
    public DuplicateBurst(RideClient client, SimulatorProperties properties, SimulatorStats stats) {
        this(
                client,
                properties,
                stats,
                RandomGenerator.getDefault(),
                RideSimulator.Sleeper.THREAD,
                DuplicateBurst::fixedPool
        );
    }

    DuplicateBurst(RideClient client,
                   SimulatorProperties properties,
                   SimulatorStats stats,
                   RandomGenerator random,
                   RideSimulator.Sleeper sleeper,
                   IntFunction<ExecutorService> poolFactory) {
        this.client = Objects.requireNonNull(client, "client cannot be null");
        this.properties = Objects.requireNonNull(properties, "properties cannot be null");
        this.stats = Objects.requireNonNull(stats, "stats cannot be null");
        this.random = Objects.requireNonNull(random, "random cannot be null");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper cannot be null");
        this.poolFactory = Objects.requireNonNull(poolFactory, "poolFactory cannot be null");
    }

    private static ExecutorService fixedPool(int copies) {
        AtomicInteger threadNumber = new AtomicInteger();
        return Executors.newFixedThreadPool(
                copies,
                runnable -> new Thread(runnable, "duplicate-" + threadNumber.incrementAndGet())
        );
    }

    /**
     * Sends {@link SimulatorProperties#duplicates()} copies of one booking concurrently and collects all answers.
     */
    public BurstOutcome burstOnce() {
        stats.recordBooking();
        String rider = RideSimulator.randomRider(properties, random);
        UUID key = UUID.randomUUID();
        String body = RideSimulator.randomRide(random);
        int copies = properties.duplicates();

        CountDownLatch ready = new CountDownLatch(copies);
        CountDownLatch start = new CountDownLatch(1);
        AtomicBoolean aborted = new AtomicBoolean(false);
        List<Future<CopyResult>> futures = new ArrayList<>(copies);

        try (ExecutorService pool = Objects.requireNonNull(poolFactory.apply(copies), "pool cannot be null")) {
            try {
                for (int i = 0; i < copies; i++) {
                    futures.add(pool.submit(() -> sendCopy(rider, key, body, ready, start, aborted)));
                }
                awaitLatch(ready, "Timed out waiting for burst threads to reach the start gate");
            } catch (RuntimeException e) {
                aborted.set(true);
                throw e;
            } finally {
                start.countDown();
            }
        }

        List<CopyResult> results = collect(futures);
        return summarize(key, results);
    }

    private CopyResult sendCopy(String rider,
                                UUID key,
                                String body,
                                CountDownLatch ready,
                                CountDownLatch start,
                                AtomicBoolean aborted) {
        ready.countDown();
        awaitLatch(start, "Timed out waiting for burst start gate");
        if (aborted.get()) {
            return new CopyResult(null, Optional.empty());
        }
        Duration backoff = FIRST_BACKOFF;
        BookingAnswer firstAnswer = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            stats.recordAttempt();
            BookingAnswer answer = client.book(rider, key, body);
            if (attempt == 1) {
                firstAnswer = answer;
            }
            if (answer.isDefinitive()) {
                return new CopyResult(firstAnswer, Optional.of(answer));
            }
            sleeper.sleep(backoff);
            backoff = backoff.multipliedBy(2);
        }
        return new CopyResult(firstAnswer, Optional.empty());
    }

    private void awaitLatch(CountDownLatch latch, String timeoutMessage) {
        try {
            if (!latch.await(GATE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
                throw new IllegalStateException(timeoutMessage);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted during duplicate burst", e);
        }
    }

    private List<CopyResult> collect(List<Future<CopyResult>> futures) {
        List<CopyResult> results = new ArrayList<>(futures.size());
        for (Future<CopyResult> future : futures) {
            try {
                results.add(future.get());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted collecting burst answers", e);
            } catch (ExecutionException e) {
                if (e.getCause() instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw new IllegalStateException("Burst copy failed", e.getCause());
            }
        }
        return results;
    }

    private BurstOutcome summarize(UUID key, List<CopyResult> results) {
        long createdOnFirstAttempt = results.stream()
                .filter(result -> result.firstAnswer() != null && result.firstAnswer().status() == 201)
                .count();
        int refusedInFlight = (int) results.stream()
                .filter(result -> result.firstAnswer() != null && result.firstAnswer().status() == 409)
                .count();
        int booked = createdOnFirstAttempt > 0 ? 1 : 0;
        int replayed = (int) Math.max(0L, createdOnFirstAttempt - 1L);

        Set<String> bodies201 = new LinkedHashSet<>();
        Integer otherDefinitiveStatus = null;
        int unanswered = 0;
        for (CopyResult result : results) {
            Optional<BookingAnswer> definitive = result.definitive();
            if (definitive.isEmpty()) {
                unanswered++;
                continue;
            }
            BookingAnswer answer = definitive.get();
            if (answer.status() == 201) {
                bodies201.add(answer.body());
            } else if (otherDefinitiveStatus == null) {
                otherDefinitiveStatus = answer.status();
            }
        }

        if (!bodies201.isEmpty()) {
            stats.recordDefinitiveAnswer(201);
        } else if (otherDefinitiveStatus != null) {
            stats.recordDefinitiveAnswer(otherDefinitiveStatus);
        } else {
            stats.recordNoDefinitiveAnswer();
        }

        if (bodies201.size() > 1) {
            log.warn("Burst {} received {} differing 201 bodies: {}", key, bodies201.size(), bodies201);
        }
        if (otherDefinitiveStatus != null) {
            log.warn("Burst {} received unexpected definitive status {}", key, otherDefinitiveStatus);
        }
        if (unanswered > 0) {
            log.warn("Burst {} had {} copy/copies with no definitive answer in {} attempts",
                    key, unanswered, MAX_ATTEMPTS);
        }

        log.info("Burst {}: {} booked, {} refused in flight, {} replayed",
                key, booked, refusedInFlight, replayed);
        return new BurstOutcome(key, booked, refusedInFlight, replayed, bodies201.size() <= 1, unanswered);
    }

    private record CopyResult(BookingAnswer firstAnswer, Optional<BookingAnswer> definitive) {
    }

    record BurstOutcome(
            UUID key,
            int booked,
            int refusedInFlight,
            int replayed,
            boolean consistent201Bodies,
            int unanswered
    ) {
    }
}
