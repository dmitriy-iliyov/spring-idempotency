
package io.github.idempotency.ride.reaper;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IdempotencyRecordReaperUnitTest {

    private static final int BATCH_SIZE = 500;

    @Mock
    private IdempotencyRecordRepository repository;

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private IdempotencyRecordReaper tested;

    @BeforeEach
    void setUp() {
        ReaperProperties properties = new ReaperProperties(
                Duration.ofMinutes(1),
                Duration.ofMinutes(5),
                BATCH_SIZE
        );

        tested = new IdempotencyRecordReaper(repository, properties, registry);
    }

    @AfterEach
    void tearDown() {
        registry.close();
        Logger reaperLogger = (Logger) LoggerFactory.getLogger(IdempotencyRecordReaper.class);
        reaperLogger.detachAndStopAllAppenders();
        reaperLogger.setLevel(null);
    }

    @Test
    @DisplayName("UT reap() when nothing has expired should make one pass and delete nothing")
    void reap_whenNothingHasExpired_shouldMakeOnePassAndDeleteNothing() {
        // given
        when(repository.deleteExpired(BATCH_SIZE)).thenReturn(0);

        // when
        int deleted = tested.reap();

        // then
        assertThat(deleted).isZero();
        assertThat(deletedCount("expired")).isZero();
        assertThat(deletedCount("stuck")).isZero();
        verify(repository, times(1)).deleteExpired(BATCH_SIZE);
    }

    @Test
    @DisplayName("UT reap() when full batches come back should keep deleting until a batch comes back short")
    void reap_whenFullBatchesComeBack_shouldKeepDeletingUntilBatchComesBackShort() {
        // given
        when(repository.deleteExpired(BATCH_SIZE))
                .thenReturn(BATCH_SIZE, BATCH_SIZE, 7);

        // when
        int deleted = tested.reap();

        // then
        assertThat(deleted).isEqualTo(2 * BATCH_SIZE + 7);
        assertThat(deletedCount("expired")).isEqualTo(2 * BATCH_SIZE + 7);
        assertThat(deletedCount("stuck")).isZero();
        verify(repository, times(3)).deleteExpired(BATCH_SIZE);
    }

    @Test
    @DisplayName("UT reap() when the last full batch emptied the table should stop after one empty pass")
    void reap_whenLastFullBatchEmptiedTable_shouldStopAfterOneEmptyPass() {
        // given
        when(repository.deleteExpired(BATCH_SIZE))
                .thenReturn(BATCH_SIZE, 0);

        // when
        int deleted = tested.reap();

        // then
        assertThat(deleted).isEqualTo(BATCH_SIZE);
        assertThat(deletedCount("expired")).isEqualTo(BATCH_SIZE);
        assertThat(deletedCount("stuck")).isZero();
        verify(repository, times(2)).deleteExpired(BATCH_SIZE);
    }

    @Test
    @DisplayName("UT reap() when both sweeps return full batches should run each until short and return the sum")
    void reap_whenBothSweepsReturnFullBatches_shouldRunEachUntilShortAndReturnSum() {
        // given
        when(repository.deleteExpired(BATCH_SIZE))
                .thenReturn(BATCH_SIZE, 7);
        when(repository.deleteStuckInProcess(IdempotencyRecordReaper.STUCK_AFTER, BATCH_SIZE))
                .thenReturn(BATCH_SIZE, BATCH_SIZE, 3);

        // when
        int deleted = tested.reap();

        // then
        assertThat(deleted).isEqualTo(BATCH_SIZE + 7 + 2 * BATCH_SIZE + 3);
        assertThat(deletedCount("expired")).isEqualTo(BATCH_SIZE + 7);
        assertThat(deletedCount("stuck")).isEqualTo(2 * BATCH_SIZE + 3);
        verify(repository, times(2)).deleteExpired(BATCH_SIZE);
        verify(repository, times(3)).deleteStuckInProcess(IdempotencyRecordReaper.STUCK_AFTER, BATCH_SIZE);
    }

    @Test
    @DisplayName("UT reap() when only records left in process are found should delete them in one short pass")
    void reap_whenOnlyRecordsLeftInProcessFound_shouldDeleteThemInOneShortPass() {
        // given
        when(repository.deleteExpired(BATCH_SIZE)).thenReturn(0);
        when(repository.deleteStuckInProcess(IdempotencyRecordReaper.STUCK_AFTER, BATCH_SIZE)).thenReturn(4);

        // when
        int deleted = tested.reap();

        // then
        assertThat(deleted).isEqualTo(4);
        assertThat(deletedCount("expired")).isZero();
        assertThat(deletedCount("stuck")).isEqualTo(4);
        verify(repository, times(1)).deleteExpired(BATCH_SIZE);
        verify(repository, times(1)).deleteStuckInProcess(IdempotencyRecordReaper.STUCK_AFTER, BATCH_SIZE);
    }

    @Test
    @DisplayName("UT reap() when called repeatedly should accumulate each reason and keep counts on an empty run")
    void reap_whenCalledRepeatedly_shouldAccumulateEachReasonAndKeepCountsOnEmptyRun() {
        // given
        when(repository.deleteExpired(BATCH_SIZE)).thenReturn(3, 5, 0);
        when(repository.deleteStuckInProcess(IdempotencyRecordReaper.STUCK_AFTER, BATCH_SIZE)).thenReturn(2, 7, 0);

        // when
        int firstRun = tested.reap();
        int secondRun = tested.reap();
        int emptyRun = tested.reap();

        // then
        assertThat(firstRun).isEqualTo(5);
        assertThat(secondRun).isEqualTo(12);
        assertThat(emptyRun).isZero();
        assertThat(deletedCount("expired")).isEqualTo(8);
        assertThat(deletedCount("stuck")).isEqualTo(9);
    }

    @Test
    @DisplayName("UT reap() when an expired batch fails should retain the count of completed batches")
    void reap_whenExpiredBatchFails_shouldRetainCountOfCompletedBatches() {
        // given
        IllegalStateException failure = new IllegalStateException("deletion failed");
        when(repository.deleteExpired(BATCH_SIZE)).thenReturn(BATCH_SIZE).thenThrow(failure);

        // when / then
        assertThatThrownBy(tested::reap).isSameAs(failure);
        assertThat(deletedCount("expired")).isEqualTo(BATCH_SIZE);
        assertThat(deletedCount("stuck")).isZero();
    }

    @Test
    @DisplayName("UT reap() when a stuck batch fails should retain completed counts for both reasons")
    void reap_whenStuckBatchFails_shouldRetainCompletedCountsForBothReasons() {
        // given
        IllegalStateException failure = new IllegalStateException("deletion failed");
        when(repository.deleteExpired(BATCH_SIZE)).thenReturn(7);
        when(repository.deleteStuckInProcess(IdempotencyRecordReaper.STUCK_AFTER, BATCH_SIZE))
                .thenReturn(BATCH_SIZE).thenThrow(failure);

        // when / then
        assertThatThrownBy(tested::reap).isSameAs(failure);
        assertThat(deletedCount("expired")).isEqualTo(7);
        assertThat(deletedCount("stuck")).isEqualTo(BATCH_SIZE);
    }

    @Test
    @DisplayName("UT constructor when repository is null should throw NullPointerException")
    void constructor_whenRepositoryIsNull_shouldThrowNullPointerException() {
        // when / then
        assertThatThrownBy(() ->
                new IdempotencyRecordReaper(null,
                        new ReaperProperties(
                                Duration.ofMinutes(1),
                                Duration.ofMinutes(5),
                                BATCH_SIZE
                        ), registry))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("repository cannot be null");
    }

    @Test
    @DisplayName("UT constructor when properties is null should throw NullPointerException")
    void constructor_whenPropertiesIsNull_shouldThrowNullPointerException() {
        // when / then
        assertThatThrownBy(() -> new IdempotencyRecordReaper(repository, null, registry))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("properties cannot be null");
    }

    @Test
    @DisplayName("UT constructor when registry is null should throw NullPointerException")
    void constructor_whenRegistryIsNull_shouldThrowNullPointerException() {
        // given
        ReaperProperties properties = new ReaperProperties(
                Duration.ofMinutes(1),
                Duration.ofMinutes(5),
                BATCH_SIZE
        );

        // when / then
        assertThatThrownBy(() -> new IdempotencyRecordReaper(repository, properties, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("registry cannot be null");
    }

    private double deletedCount(String reason) {
        return registry.get("rides.reaper.deleted").tag("reason", reason).counter().count();
    }

    @Test
    @DisplayName("UT reap() when it deleted records should log one INFO line with both counts and the duration")
    void reap_whenItDeletedRecords_shouldLogOneInfoLine() {
        // given
        when(repository.deleteExpired(BATCH_SIZE)).thenReturn(3, 0);
        when(repository.deleteStuckInProcess(IdempotencyRecordReaper.STUCK_AFTER, BATCH_SIZE)).thenReturn(2, 0);
        ListAppender<ILoggingEvent> lines = captureLog(Level.DEBUG);

        // when
        tested.reap();

        // then
        assertThat(lines.list).hasSize(1);
        ILoggingEvent line = lines.list.get(0);
        assertThat(line.getLevel()).isEqualTo(Level.INFO);
        assertThat(keyValue(line, "expired")).isEqualTo("3");
        assertThat(keyValue(line, "stuck")).isEqualTo("2");
        assertThat(keyValue(line, "duration_ms")).isNotNull();
    }

    @Test
    @DisplayName("UT reap() when it deleted nothing should log one DEBUG line and no INFO line")
    void reap_whenItDeletedNothing_shouldLogOneDebugLine() {
        // given
        when(repository.deleteExpired(BATCH_SIZE)).thenReturn(0);
        when(repository.deleteStuckInProcess(IdempotencyRecordReaper.STUCK_AFTER, BATCH_SIZE)).thenReturn(0);
        ListAppender<ILoggingEvent> lines = captureLog(Level.DEBUG);

        // when
        tested.reap();

        // then
        assertThat(lines.list).hasSize(1);
        ILoggingEvent line = lines.list.get(0);
        assertThat(line.getLevel()).isEqualTo(Level.DEBUG);
        assertThat(keyValue(line, "expired")).isEqualTo("0");
        assertThat(keyValue(line, "stuck")).isEqualTo("0");
    }

    /**
     * @param level the level the reaper's logger is set to for the test, so that a DEBUG run is not filtered out
     * @return the appender collecting the reaper's lines, detached in {@link #tearDown()}
     */
    private ListAppender<ILoggingEvent> captureLog(Level level) {
        Logger reaperLogger = (Logger) LoggerFactory.getLogger(IdempotencyRecordReaper.class);
        reaperLogger.setLevel(level);
        ListAppender<ILoggingEvent> lines = new ListAppender<>();
        lines.start();
        reaperLogger.addAppender(lines);
        return lines;
    }

    private static String keyValue(ILoggingEvent line, String key) {
        return line.getKeyValuePairs() == null ? null : line.getKeyValuePairs().stream()
                .filter(pair -> key.equals(pair.key))
                .map(pair -> String.valueOf(pair.value))
                .findFirst()
                .orElse(null);
    }
}
