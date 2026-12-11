package io.github.idempotency.ride.booking;

/**
 * The ride has already been cancelled.
 */
public class RideAlreadyCancelledException extends RuntimeException {

    public RideAlreadyCancelledException(long rideId) {
        super("Ride %d has already been cancelled".formatted(rideId));
    }
}
