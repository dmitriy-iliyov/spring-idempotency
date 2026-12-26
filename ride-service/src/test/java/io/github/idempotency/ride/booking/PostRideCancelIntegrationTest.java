package io.github.idempotency.ride.booking;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.idempotency.ride.support.RequiresDocker;
import io.github.idempotency.ride.support.TestInfrastructure;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestConstructor;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The cancellation endpoint over HTTP on a running server, with idempify and PostgreSQL behind it. Its context is
 * closed after the class, so its connection pool does not stay open beside the pools of the other test classes.
 */
@RequiresDocker
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class PostRideCancelIntegrationTest {

    private static final String RIDER = "rider@example.com";
    private static final String SECOND_RIDER = "second-rider@example.com";
    private static final String BOOKING_BODY = """
            {"origin": {"lat": 52.5200066, "lon": 13.404954}, "target": {"lat": 52.3675734, "lon": 4.9041389}}
            """;
    private static final String CANCELLATION_BODY = """
            {"reason": "Change of plans"}
            """;

    private final TestRestTemplate rest;
    private final JdbcClient jdbc;
    private final ObjectMapper objectMapper;

    PostRideCancelIntegrationTest(TestRestTemplate rest, JdbcClient jdbc, ObjectMapper objectMapper) {
        this.rest = rest;
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
    }

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        TestInfrastructure.register(registry);
    }

    @BeforeEach
    void setUp() {
        jdbc.sql("TRUNCATE outbox_events, idempotent_operations, audit_records, rides, users RESTART IDENTITY CASCADE").update();
        jdbc.sql("INSERT INTO users (email, stripe_customer_id) VALUES (?, 'cus_rider')").param(RIDER).update();
        jdbc.sql("INSERT INTO users (email, stripe_customer_id) VALUES (?, 'cus_second_rider')")
                .param(SECOND_RIDER).update();
    }

    @Test
    @DisplayName("IT cancel() when another rider reuses the key should answer 422 and change nothing")
    void cancel_whenAnotherRiderReusesKey_shouldAnswerUnprocessableAndChangeNothing() throws Exception {
        // given
        ResponseEntity<String> booked = book(RIDER, UUID.randomUUID().toString());
        assertThat(booked.getStatusCode()).as(booked.getBody()).isEqualTo(HttpStatus.CREATED);
        long rideId = objectMapper.readTree(booked.getBody()).get("id").asLong();
        String cancellationKey = UUID.randomUUID().toString();
        ResponseEntity<String> cancelled = cancel(RIDER, rideId, cancellationKey);
        assertThat(cancelled.getStatusCode()).as(cancelled.getBody()).isEqualTo(HttpStatus.OK);
        Map<String, Object> rideAfterCancellation = rideRow(rideId);
        assertThat(rideAfterCancellation.get("cancelled_at")).isNotNull();
        assertThat(count("rides")).isEqualTo(1L);
        assertThat(count("audit_records")).isEqualTo(2L);
        assertThat(countCancellationAudits(rideId)).isEqualTo(1L);

        // when
        ResponseEntity<String> reused = cancel(SECOND_RIDER, rideId, cancellationKey);

        // then
        assertThat(reused.getStatusCode()).as(reused.getBody()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(objectMapper.readTree(reused.getBody()).get("type").asText())
                .isEqualTo(io.github.dmitriyiliyov.idempify.http.ProblemTypes.IDEMPOTENCY_KEY_REUSE.toString());
        assertThat(rideRow(rideId)).isEqualTo(rideAfterCancellation);
        assertThat(count("rides")).isEqualTo(1L);
        assertThat(count("audit_records")).isEqualTo(2L);
        assertThat(countCancellationAudits(rideId)).isEqualTo(1L);

        // when
        ResponseEntity<String> repeated = cancel(RIDER, rideId, cancellationKey);

        // then
        assertThat(repeated.getStatusCode()).as(repeated.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(repeated.getBody()).isEqualTo(cancelled.getBody());
        assertThat(rideRow(rideId)).isEqualTo(rideAfterCancellation);
        assertThat(count("audit_records")).isEqualTo(2L);
        assertThat(countCancellationAudits(rideId)).isEqualTo(1L);
    }

    private ResponseEntity<String> book(String user, String key) {
        return rest.postForEntity("/api/v1/rides", new HttpEntity<>(BOOKING_BODY, headers(user, key)), String.class);
    }

    private ResponseEntity<String> cancel(String user, long rideId, String key) {
        return rest.postForEntity("/api/v1/rides/%d/cancel".formatted(rideId),
                new HttpEntity<>(CANCELLATION_BODY, headers(user, key)), String.class);
    }

    private static HttpHeaders headers(String user, String key) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(HttpHeaders.AUTHORIZATION, user);
        headers.set("Idempotency-Key", key);
        return headers;
    }

    private Map<String, Object> rideRow(long rideId) {
        return jdbc.sql("SELECT * FROM rides WHERE id = ?").param(rideId).query().singleRow();
    }

    private long countCancellationAudits(long rideId) {
        return jdbc.sql("SELECT count(*) FROM audit_records WHERE action = 'CANCEL_RIDE' AND resource_id = ?")
                .param(rideId).query(Long.class).single();
    }

    private long count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Long.class).single();
    }
}
