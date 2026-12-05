package io.github.idempotency.ride.reaper;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.util.Objects;

/**
 * The application's side of idempify's operations table: idempify writes and reads its rows but never deletes an
 * expired one, so the service does.
 */
@Repository
public class IdempotencyRecordRepository {

    private final JdbcClient jdbc;

    public IdempotencyRecordRepository(JdbcClient jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc, "jdbc cannot be null");
    }

    /**
     * Deletes up to {@code limit} records whose expiry has passed by the database's clock. A record still in process
     * has no expiry and is never selected here; see {@link #deleteStuckInProcess(Duration, int)}. Rows another instance
     * is deleting at the same time are skipped rather than waited for.
     *
     * @param limit the most records to delete in this call
     * @return how many were deleted
     */
    int deleteExpired(int limit) {
        return jdbc.sql("""
                        DELETE FROM idempotent_operations
                        WHERE ctid IN (
                            SELECT ctid FROM idempotent_operations
                            WHERE expires_at < now()
                            LIMIT :limit
                            FOR UPDATE SKIP LOCKED
                        )
                        """)
                .param("limit", limit)
                .update();
    }

    /**
     * Deletes up to {@code limit} records left in process, the claims of operations whose process died before they
     * completed and whose key was never retried: they have no expiry, so {@link #deleteExpired(int)} never selects
     * them. A record is old enough once it was created more than {@code stuckAfter} ago by the database's clock, and
     * it is kept, whatever its age, while its lease is still held, or the running operation would fail to complete.
     * Rows another instance is deleting at the same time are skipped rather than waited for.
     *
     * @param stuckAfter how long a claim may plausibly stay open, far above the lease of any real operation
     * @param limit      the most records to delete in this call
     * @return how many were deleted
     */
    int deleteStuckInProcess(Duration stuckAfter, int limit) {
        return jdbc.sql("""
                        DELETE FROM idempotent_operations
                        WHERE ctid IN (
                            SELECT ctid FROM idempotent_operations
                            WHERE status = 'IN_PROCESS'
                              AND expires_at IS NULL
                              AND created_at < now() - make_interval(secs => :stuckAfterSeconds)
                              AND (lock_until IS NULL OR lock_until < now())
                            LIMIT :limit
                            FOR UPDATE SKIP LOCKED
                        )
                        """)
                .param("stuckAfterSeconds", stuckAfter.toSeconds())
                .param("limit", limit)
                .update();
    }
}
