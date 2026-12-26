package io.github.idempotency.ride.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.idempotency.ride.e2e.support.EndToEndTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PostRideCancelEndToEndTest extends EndToEndTest {

    private static final String BOOKING_BODY = """
            {"origin": {"lat": 52.5200066, "lon": 13.404954}, "target": {"lat": 52.3675734, "lon": 4.9041389},
             "client": {"appVersion": "4.2.0", "platform": "android"}}
            """;
    private static final String CANCELLATION_BODY = """
            {"reason": "Change of plans"}
            """;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("E2E cancel() when a rider cancels a ride should replay the same answer and refuse a new key")
    void cancel_whenRiderCancelsRide_shouldReplaySameAnswerAndRefuseNewKey() throws Exception {
        // given
        HttpResponse<String> booked = client().bookRide(RIDER, UUID.randomUUID().toString(), BOOKING_BODY);
        assertThat(booked.statusCode()).as(booked.body()).isEqualTo(201);
        long rideId = objectMapper.readTree(booked.body()).get("id").asLong();
        String cancellationKey = UUID.randomUUID().toString();

        // when
        HttpResponse<String> cancelled = client().cancelRide(RIDER, rideId, cancellationKey, CANCELLATION_BODY);
        HttpResponse<String> repeated = client().cancelRide(RIDER, rideId, cancellationKey, CANCELLATION_BODY);
        HttpResponse<String> newKey = client().cancelRide(RIDER, rideId, UUID.randomUUID().toString(),
                CANCELLATION_BODY);

        // then
        assertThat(cancelled.statusCode()).as(cancelled.body()).isEqualTo(200);
        JsonNode cancellation = objectMapper.readTree(cancelled.body());
        assertThat(cancellation.get("id").asLong()).isEqualTo(rideId);
        assertThat(cancellation.get("cancelledAt").asText()).isNotBlank();

        assertThat(repeated.statusCode()).as(repeated.body()).isEqualTo(200);
        assertThat(repeated.body()).isEqualTo(cancelled.body());

        assertThat(newKey.statusCode()).as(newKey.body()).isEqualTo(409);
        assertThat(objectMapper.readTree(newKey.body()).get("type").asText())
                .isEqualTo("https://dmitriy-iliyov.github.io/spring-idempotency/errors/ride-already-cancelled");
    }

    @Test
    @DisplayName("E2E cancel() when another rider cancels a ride should return 404 ride-not-found and leave it cancellable by owner")
    void cancel_whenAnotherRiderCancelsRide_shouldReturnNotFoundAndLeaveRideCancellableByOwner() throws Exception {
        // given
        HttpResponse<String> booked = client().bookRide(RIDER, UUID.randomUUID().toString(), BOOKING_BODY);
        assertThat(booked.statusCode()).as(booked.body()).isEqualTo(201);
        long rideId = objectMapper.readTree(booked.body()).get("id").asLong();

        // when
        HttpResponse<String> refused = client().cancelRide(SECOND_RIDER, rideId, UUID.randomUUID().toString(),
                CANCELLATION_BODY);
        HttpResponse<String> ownerCancel = client().cancelRide(RIDER, rideId, UUID.randomUUID().toString(),
                CANCELLATION_BODY);

        // then
        assertThat(refused.statusCode()).as(refused.body()).isEqualTo(404);
        assertThat(objectMapper.readTree(refused.body()).get("type").asText())
                .isEqualTo("https://dmitriy-iliyov.github.io/spring-idempotency/errors/ride-not-found");

        assertThat(ownerCancel.statusCode()).as(ownerCancel.body()).isEqualTo(200);
        JsonNode cancellation = objectMapper.readTree(ownerCancel.body());
        assertThat(cancellation.get("id").asLong()).isEqualTo(rideId);
        assertThat(cancellation.get("cancelledAt").asText()).isNotBlank();
    }

    @Test
    @DisplayName("E2E cancel() when a ride does not exist should return 404 ride-not-found")
    void cancel_whenRideDoesNotExist_shouldReturnNotFound() throws Exception {
        // given
        long unknownRideId = Long.MAX_VALUE;

        // when
        HttpResponse<String> response = client().cancelRide(RIDER, unknownRideId, UUID.randomUUID().toString(),
                CANCELLATION_BODY);

        // then
        assertThat(response.statusCode()).as(response.body()).isEqualTo(404);
        assertThat(objectMapper.readTree(response.body()).get("type").asText())
                .isEqualTo("https://dmitriy-iliyov.github.io/spring-idempotency/errors/ride-not-found");
    }
}
