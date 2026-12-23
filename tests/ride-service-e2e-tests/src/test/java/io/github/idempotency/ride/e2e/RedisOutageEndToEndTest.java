package io.github.idempotency.ride.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.idempotency.ride.e2e.support.EndToEndTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class RedisOutageEndToEndTest extends EndToEndTest {

    private static final String BODY = """
            {"origin": {"lat": 52.5200066, "lon": 13.404954}, "target": {"lat": 52.3675734, "lon": 4.9041389},
             "client": {"appVersion": "4.2.0", "platform": "android"}}
            """;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("E2E post() when a booking is repeated while Redis is down should answer with the same ride")
    void post_whenBookingRepeatedWhileRedisDown_shouldAnswerWithSameRide() throws Exception {
        // given
        String key = UUID.randomUUID().toString();
        HttpResponse<String> booked = client().bookRide(RIDER, key, BODY);
        assertThat(booked.statusCode()).as(booked.body()).isEqualTo(201);
        JsonNode ride = objectMapper.readTree(booked.body());

        // when
        HttpResponse<String> repeated;
        pauseRedis();
        try {
            repeated = client().bookRide(RIDER, key, BODY);
        } finally {
            unpauseRedis();
        }

        // then
        assertThat(repeated.statusCode()).as(repeated.body()).isEqualTo(201);
        JsonNode repeatedRide = objectMapper.readTree(repeated.body());
        assertThat(repeatedRide.get("id").asLong()).isEqualTo(ride.get("id").asLong());
        assertThat(repeatedRide.get("stripeChargeId").asText())
                .isEqualTo(ride.get("stripeChargeId").asText());
    }
}

