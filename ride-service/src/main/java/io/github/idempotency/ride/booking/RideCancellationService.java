package io.github.idempotency.ride.booking;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.idempotency.ride.audit.AuditAction;
import io.github.idempotency.ride.audit.AuditRecord;
import io.github.idempotency.ride.audit.AuditRepository;
import io.github.idempotency.ride.audit.AuditResourceType;
import io.github.idempotency.ride.user.User;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.Objects;

/**
 * Cancels a booked ride and records the cancellation in the audit log.
 */
@Service
public class RideCancellationService {

    private final RideRepository rideRepository;
    private final AuditRepository auditRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public RideCancellationService(
            RideRepository rideRepository,
            AuditRepository auditRepository,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        this.rideRepository = Objects.requireNonNull(rideRepository, "rideRepository cannot be null");
        this.auditRepository = Objects.requireNonNull(auditRepository, "auditRepository cannot be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper cannot be null");
        this.clock = Objects.requireNonNull(clock, "clock cannot be null");
    }

    /**
     * Cancels the caller's active ride and writes the {@code CANCEL_RIDE} audit record in the transaction the
     * idempotent call opened.
     *
     * @param user     the user cancelling the ride
     * @param originIp the address the request came from
     * @param rideId   the ride to cancel
     * @param request  why the ride is cancelled
     * @return the cancelled ride
     * @throws RideNotFoundException when the ride does not exist or belongs to another user
     * @throws RideAlreadyCancelledException when the ride has already been cancelled
     */
    public RideResponse cancel(User user, String originIp, long rideId, CancelRideRequest request) {
        return rideRepository.cancel(rideId, user.id(), clock.instant())
                .map(ride -> audited(ride, user, originIp, request))
                .orElseGet(() -> alreadyCancelledOrNotFound(user, rideId));
    }

    private RideResponse alreadyCancelledOrNotFound(User user, long rideId) {
        Ride existing = rideRepository.findByIdAndUserId(rideId, user.id())
                .orElseThrow(() -> new RideNotFoundException(rideId));

        if (existing.isCancelled()) {
            throw new RideAlreadyCancelledException(rideId);
        }

        throw new IllegalStateException(
                "Ride %d could not be cancelled although it is not cancelled".formatted(rideId)
        );
    }

    private RideResponse audited(
            Ride ride,
            User user,
            String originIp,
            CancelRideRequest request
    ) {
        auditRepository.save(new AuditRecord(
                AuditAction.CANCEL_RIDE,
                AuditResourceType.RIDE,
                ride.id(),
                user.id(),
                originIp,
                objectMapper.valueToTree(request)
        ));

        return RideResponse.from(ride);
    }
}
