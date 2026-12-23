package io.github.idempotency.ride.booking;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * A request to cancel a booked ride.
 *
 * @param reason why the rider cancels, required and at most 255 characters; stored in the audit record and keeps
 *               the body non-empty, which idempify needs for the fingerprint
 */
public record CancelRideRequest(
        @NotBlank(message = "reason must not be blank")
        @Size(max = 255, message = "reason must not exceed 255 characters")
        String reason
) {
}
