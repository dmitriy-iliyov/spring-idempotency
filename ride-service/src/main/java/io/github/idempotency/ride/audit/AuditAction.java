package io.github.idempotency.ride.audit;

/**
 * What happened to a resource. Stored by name, so a constant is never renamed.
 */
public enum AuditAction {
    CREATE_RIDE,
    CANCEL_RIDE
}
