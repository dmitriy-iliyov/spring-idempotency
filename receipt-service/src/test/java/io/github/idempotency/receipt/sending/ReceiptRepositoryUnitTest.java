package io.github.idempotency.receipt.sending;

import io.github.idempotency.contract.ReceiptJob;
import io.github.idempotency.receipt.support.ReceiptJobs;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.simple.JdbcClient;

import java.sql.Timestamp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The statement the repository hands to the database and what it makes of the answer. What PostgreSQL does with the
 * statement is {@link ReceiptRepositoryIntegrationTest}'s.
 */
@ExtendWith(MockitoExtension.class)
class ReceiptRepositoryUnitTest {

    @Mock
    private JdbcClient jdbc;

    // every param(...) hands the same statement back, as JdbcClient's fluent API does
    private final JdbcClient.StatementSpec statement = mock(JdbcClient.StatementSpec.class, RETURNS_SELF);

    private ReceiptRepository tested;

    @BeforeEach
    void setUp() {
        tested = new ReceiptRepository(jdbc);
    }

    @Test
    @DisplayName("UT saveIfAbsent() when the insert stores a row should report the receipt stored")
    void saveIfAbsent_whenInsertStoresRow_shouldReportReceiptStored() {
        // given
        givenInsertAffects(1);

        // when
        boolean stored = tested.saveIfAbsent(ReceiptJobs.job(7L));

        // then
        assertThat(stored).isTrue();
    }

    @Test
    @DisplayName("UT saveIfAbsent() when the ride already has a receipt should report nothing stored")
    void saveIfAbsent_whenRideAlreadyHasReceipt_shouldReportNothingStored() {
        // given - ON CONFLICT DO NOTHING answers zero rows
        givenInsertAffects(0);

        // when
        boolean stored = tested.saveIfAbsent(ReceiptJobs.job(7L));

        // then
        assertThat(stored).isFalse();
    }

    @Test
    @DisplayName("UT saveIfAbsent() should insert the job's receipt and leave a ride that has one untouched")
    void saveIfAbsent_shouldInsertJobReceiptAndLeaveRideThatHasOneUntouched() {
        // given
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        givenInsertAffects(1);

        // when
        tested.saveIfAbsent(ReceiptJobs.job(7L));

        // then
        verify(jdbc).sql(sql.capture());
        assertThat(sql.getValue())
                .contains("INSERT INTO receipts")
                .contains("ON CONFLICT (ride_id) DO NOTHING");
    }

    @Test
    @DisplayName("UT saveIfAbsent() should bind every field of the job to the statement")
    void saveIfAbsent_shouldBindEveryFieldOfJobToStatement() {
        // given
        ReceiptJob job = ReceiptJobs.job(7L);
        givenInsertAffects(1);

        // when
        tested.saveIfAbsent(job);

        // then
        verify(statement).param("rideId", 7L);
        verify(statement).param("userId", 3L);
        verify(statement).param("chargeId", "ch_7");
        verify(statement).param("amount", 2000L);
        verify(statement).param("currency", "usd");
        verify(statement).param("chargedAt", Timestamp.from(job.chargedAt()));
    }

    @Test
    @DisplayName("UT constructor when jdbc is null should throw NullPointerException")
    void constructor_whenJdbcIsNull_shouldThrowNullPointerException() {
        // when / then
        assertThatThrownBy(() -> new ReceiptRepository(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("jdbc cannot be null");
    }

    private void givenInsertAffects(int rows) {
        when(jdbc.sql(anyString())).thenReturn(statement);
        when(statement.update()).thenReturn(rows);
    }
}