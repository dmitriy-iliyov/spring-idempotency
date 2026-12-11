package io.github.idempotency.ride.booking;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.idempotency.ride.audit.AuditAction;
import io.github.idempotency.ride.audit.AuditRecord;
import io.github.idempotency.ride.audit.AuditRepository;
import io.github.idempotency.ride.audit.AuditResourceType;
import io.github.idempotency.ride.user.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Optional;

import static io.github.idempotency.ride.booking.TestRides.CHARGED_AT;
import static io.github.idempotency.ride.booking.TestRides.KEY;
import static io.github.idempotency.ride.booking.TestRides.ORIGIN;
import static io.github.idempotency.ride.booking.TestRides.TARGET;
import static io.github.idempotency.ride.booking.TestRides.USER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RideCancellationServiceUnitTest {

    private static final String ORIGIN_IP = "203.0.113.7";
    private static final long RIDE_ID = 7L;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Clock clock = Clock.fixed(CHARGED_AT, ZoneOffset.UTC);

    @Mock
    private RideRepository rideRepository;

    @Mock
    private AuditRepository auditRepository;

    private RideCancellationService tested;

    @BeforeEach
    void setUp() {
        tested = new RideCancellationService(rideRepository, auditRepository, objectMapper, clock);
    }

    @Test
    @DisplayName("UT cancel() when the ride is active should cancel and audit it")
    void cancel_whenRideIsActive_shouldCancelAndAuditIt() {
        // given
        CancelRideRequest request = new CancelRideRequest("Change of plans");
        Ride cancelled = new Ride(
                RIDE_ID, USER.id(), KEY, ORIGIN, TARGET, 2000L, "usd",
                "ch_123", CHARGED_AT, CHARGED_AT, CHARGED_AT
        );
        when(rideRepository.cancel(RIDE_ID, USER.id(), CHARGED_AT))
                .thenReturn(Optional.of(cancelled));

        // when
        RideResponse response = tested.cancel(USER, ORIGIN_IP, RIDE_ID, request);

        // then
        assertThat(response).isEqualTo(RideResponse.from(cancelled));

        ArgumentCaptor<AuditRecord> audit = ArgumentCaptor.forClass(AuditRecord.class);
        verify(auditRepository).save(audit.capture());
        assertThat(audit.getValue().action()).isEqualTo(AuditAction.CANCEL_RIDE);
        assertThat(audit.getValue().resourceType()).isEqualTo(AuditResourceType.RIDE);
        assertThat(audit.getValue().resourceId()).isEqualTo(RIDE_ID);
        assertThat(audit.getValue().userId()).isEqualTo(USER.id());
        assertThat(audit.getValue().originIp()).isEqualTo(ORIGIN_IP);
        assertThat(audit.getValue().data()).isEqualTo(objectMapper.valueToTree(request));
    }

    @Test
    @DisplayName("UT cancel() when the ride does not exist should throw RideNotFoundException")
    void cancel_whenRideDoesNotExist_shouldThrowRideNotFoundException() {
        // given
        when(rideRepository.cancel(RIDE_ID, USER.id(), CHARGED_AT))
                .thenReturn(Optional.empty());
        when(rideRepository.findByIdAndUserId(RIDE_ID, USER.id()))
                .thenReturn(Optional.empty());

        // when / then
        assertThatThrownBy(() -> tested.cancel(
                USER, ORIGIN_IP, RIDE_ID, new CancelRideRequest("Change of plans")))
                .isInstanceOf(RideNotFoundException.class)
                .hasMessage("Ride 7 was not found");

        verifyNoInteractions(auditRepository);
    }

    @Test
    @DisplayName("UT cancel() when the ride belongs to another user should throw RideNotFoundException")
    void cancel_whenRideBelongsToAnotherUser_shouldThrowRideNotFoundException() {
        // given
        when(rideRepository.cancel(RIDE_ID, USER.id(), CHARGED_AT))
                .thenReturn(Optional.empty());
        when(rideRepository.findByIdAndUserId(RIDE_ID, USER.id()))
                .thenReturn(Optional.empty());

        // when / then
        assertThatThrownBy(() -> tested.cancel(
                USER, ORIGIN_IP, RIDE_ID, new CancelRideRequest("Change of plans")))
                .isInstanceOf(RideNotFoundException.class);

        verifyNoInteractions(auditRepository);
    }

    @Test
    @DisplayName("UT cancel() when the ride is already cancelled should throw RideAlreadyCancelledException")
    void cancel_whenRideIsAlreadyCancelled_shouldThrowRideAlreadyCancelledException() {
        // given
        Ride alreadyCancelled = new Ride(
                RIDE_ID, USER.id(), KEY, ORIGIN, TARGET, 2000L, "usd",
                "ch_123", CHARGED_AT, CHARGED_AT, CHARGED_AT
        );
        when(rideRepository.cancel(RIDE_ID, USER.id(), CHARGED_AT))
                .thenReturn(Optional.empty());
        when(rideRepository.findByIdAndUserId(RIDE_ID, USER.id()))
                .thenReturn(Optional.of(alreadyCancelled));

        // when / then
        assertThatThrownBy(() -> tested.cancel(
                USER, ORIGIN_IP, RIDE_ID, new CancelRideRequest("Change of plans")))
                .isInstanceOf(RideAlreadyCancelledException.class)
                .hasMessage("Ride 7 has already been cancelled");

        verifyNoInteractions(auditRepository);
    }
}
