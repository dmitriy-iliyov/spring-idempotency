package io.github.idempotency.ride.booking;

import io.github.dmitriyiliyov.idempify.core.Idempotent;
import io.github.dmitriyiliyov.idempify.core.ProcessorTypeToggle;
import io.github.idempotency.ride.web.Caller;
import io.github.idempotency.ride.web.IdempotencyKey;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * The cancellation endpoint: cancels one of the caller's rides, on idempify's
 * {@link ProcessorTypeToggle#TRANSACTIONAL_BLOCKING} processor.
 */
@RestController
@RequestMapping("/api/v1/rides")
public class RideCancellationController {

    private final RideCancellationService cancellationService;

    public RideCancellationController(RideCancellationService cancellationService) {
        this.cancellationService = cancellationService;
    }

    /**
     * Cancels a ride once per Idempotency-Key. The cancellation and its audit record are committed together.
     */
    @PostMapping("/{id}/cancel")
    @ResponseStatus(HttpStatus.OK)
    @Idempotent(processorType = ProcessorTypeToggle.TRANSACTIONAL_BLOCKING)
    public RideResponse cancel(
            @RequestAttribute(Caller.ATTRIBUTE) Caller caller,
            @IdempotencyKey UUID idempotencyKey,
            @PathVariable long id,
            @Valid @RequestBody CancelRideRequest request
    ) {
        return cancellationService.cancel(caller.user(), caller.originIp(), id, request);
    }
}
