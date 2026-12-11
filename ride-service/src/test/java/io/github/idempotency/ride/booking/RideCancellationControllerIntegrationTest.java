package io.github.idempotency.ride.booking;

import io.github.idempotency.ride.web.Caller;
import io.github.idempotency.ride.web.IdempifyAdviceConfig;
import io.github.idempotency.ride.web.ProblemTypes;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static io.github.idempotency.ride.booking.TestRides.KEY;
import static io.github.idempotency.ride.booking.TestRides.ORIGIN;
import static io.github.idempotency.ride.booking.TestRides.TARGET;
import static io.github.idempotency.ride.booking.TestRides.USER;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(RideCancellationController.class)
@Import(IdempifyAdviceConfig.class)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class RideCancellationControllerIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-11-18T10:15:30Z");
    private static final Caller CALLER = new Caller(USER, "203.0.113.7");
    private static final String BODY = """
            {"reason": "Change of plans"}
            """;

    private final MockMvc mvc;

    @MockitoBean
    private RideCancellationService cancellationService;

    RideCancellationControllerIntegrationTest(MockMvc mvc) {
        this.mvc = mvc;
    }

    @Test
    @DisplayName("IT cancel() when the ride is cancelled should answer 200 with the cancelled ride")
    void cancel_whenRideIsCancelled_shouldAnswerOkWithCancelledRide() throws Exception {
        // given
        Ride cancelled = new Ride(
                7L, USER.id(), KEY, ORIGIN, TARGET, 2000L, "usd",
                "ch_123", NOW, NOW, NOW
        );
        when(cancellationService.cancel(
                USER, "203.0.113.7", 7L, new CancelRideRequest("Change of plans")))
                .thenReturn(RideResponse.from(cancelled));

        // when / then
        cancel(BODY).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(7))
                .andExpect(jsonPath("$.stripeChargeId").value("ch_123"))
                .andExpect(jsonPath("$.cancelledAt").value(NOW.toString()));
    }

    @Test
    @DisplayName("IT cancel() when the reason is blank should answer 400 with validation details")
    void cancel_whenReasonIsBlank_shouldAnswerBadRequestWithValidationDetails() throws Exception {
        // when / then
        cancel("""
                {"reason": "   "}
                """).andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value(ProblemTypes.VALIDATION_FAILED.toString()))
                .andExpect(jsonPath("$.errors[0].field").value("reason"))
                .andExpect(jsonPath("$.errors[0].message").value("reason must not be blank"));

        verifyNoInteractions(cancellationService);
    }

    @Test
    @DisplayName("IT cancel() when the reason exceeds 255 characters should answer 400")
    void cancel_whenReasonExceeds255Characters_shouldAnswerBadRequest() throws Exception {
        // when / then
        cancel("""
                {"reason": "%s"}
                """.formatted("x".repeat(256)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(ProblemTypes.VALIDATION_FAILED.toString()))
                .andExpect(jsonPath("$.errors[0].field").value("reason"))
                .andExpect(jsonPath("$.errors[0].message").value("reason must not exceed 255 characters"));

        verifyNoInteractions(cancellationService);
    }

    @Test
    @DisplayName("IT cancel() when the ride does not exist should answer 404")
    void cancel_whenRideDoesNotExist_shouldAnswerNotFound() throws Exception {
        // given
        when(cancellationService.cancel(
                USER, "203.0.113.7", 7L, new CancelRideRequest("Change of plans")))
                .thenThrow(new RideNotFoundException(7L));

        // when / then
        cancel(BODY).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value(ProblemTypes.RIDE_NOT_FOUND.toString()))
                .andExpect(jsonPath("$.title").value("Ride not found"));
    }

    @Test
    @DisplayName("IT cancel() when the ride is already cancelled should answer 409")
    void cancel_whenRideIsAlreadyCancelled_shouldAnswerConflict() throws Exception {
        // given
        when(cancellationService.cancel(
                USER, "203.0.113.7", 7L, new CancelRideRequest("Change of plans")))
                .thenThrow(new RideAlreadyCancelledException(7L));

        // when / then
        cancel(BODY).andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value(ProblemTypes.RIDE_ALREADY_CANCELLED.toString()))
                .andExpect(jsonPath("$.title").value("Ride already cancelled"));
    }

    private ResultActions cancel(String body) throws Exception {
        return mvc.perform(post("/api/v1/rides/7/cancel")
                .requestAttr(Caller.ATTRIBUTE, CALLER)
                .header("Idempotency-Key", KEY.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    @TestConfiguration
    static class FixedClock {

        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }
}
