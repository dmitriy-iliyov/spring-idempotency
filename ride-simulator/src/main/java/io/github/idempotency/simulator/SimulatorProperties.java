package io.github.idempotency.simulator;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

import java.util.List;

/**
 * Where the simulator books and for whom.
 *
 * @param baseUrl     the ride-service to book against
 * @param riders      the emails of the riders it books for, users ride-service knows
 * @param failureRate the share of bookings whose first answer is lost, between 0.0 and 1.0
 * @param scenario    which failure scenario the runner plays
 * @param duplicates  number of identical copies sent together in {@link Scenario#CONCURRENT_DUPLICATES}
 */
@Validated
@ConfigurationProperties("simulator")
public record SimulatorProperties(
        @NotBlank @DefaultValue("http://localhost:8080") String baseUrl,
        @NotEmpty @DefaultValue({"local.user@example.com", "second.user@example.com", "third.user@example.com"})
        List<String> riders,
        @DecimalMin("0.0") @DecimalMax("1.0") @DefaultValue("0.3") double failureRate,
        @NotNull @DefaultValue("lost-answer") Scenario scenario,
        @Min(2) @DefaultValue("5") int duplicates
) {

    public enum Scenario {
        LOST_ANSWER,
        CONCURRENT_DUPLICATES,
        CHANGED_BODY
    }
}
