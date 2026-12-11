package io.github.idempotency.ride.booking;

/**
 * The ride does not exist or does not belong to the requesting user.
 */
public class RideNotFoundException extends RuntimeException {

    public RideNotFoundException(long rideId) {
        super("Ride %d was not found".formatted(rideId));
    }
}
