package io.github.idempotency.receipt.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.PartitionInfo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.KafkaUtils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InboxConfigUnitTest {

    private static final String PAYLOAD = "{\"rideId\":10}";

    private final InboxConfig tested = new InboxConfig();

    @Mock
    private KafkaTemplate<Object, Object> kafkaTemplate;

    @Mock
    private Consumer<?, ?> consumer;

    @Mock
    private MessageListenerContainer container;

    @Captor
    private ArgumentCaptor<ProducerRecord<Object, Object>> deadLetter;

    @Test
    @DisplayName("UT rideReceiptsTopic() should declare ride-receipts with the configured partitions and replicas")
    void rideReceiptsTopic_shouldDeclareRideReceiptsWithConfiguredPartitionsAndReplicas() {
        // when
        NewTopic topic = tested.rideReceiptsTopic(6, (short) 3);

        // then
        assertThat(topic.name()).isEqualTo("ride-receipts");
        assertThat(topic.numPartitions()).isEqualTo(6);
        assertThat(topic.replicationFactor()).isEqualTo((short) 3);
    }

    @Test
    @DisplayName("UT rideReceiptsDeadLetterTopic() should declare ride-receipts-dlt with the partitions of the topic it backs")
    void rideReceiptsDeadLetterTopic_shouldDeclareDeadLetterTopicWithPartitionsOfTopicItBacks() {
        // when
        NewTopic receipts = tested.rideReceiptsTopic(6, (short) 3);
        NewTopic deadLetters = tested.rideReceiptsDeadLetterTopic(6, (short) 3);

        // then
        assertThat(deadLetters.name()).isEqualTo("ride-receipts-dlt");
        assertThat(deadLetters.numPartitions()).isEqualTo(receipts.numPartitions());
        assertThat(deadLetters.replicationFactor()).isEqualTo(receipts.replicationFactor());
    }

    @Test
    @DisplayName("UT receiptJobErrorHandler() when a job keeps failing should retry it three times, then publish it to the dead letter topic on its partition")
    void receiptJobErrorHandler_whenJobKeepsFailing_shouldRetryThreeTimesThenPublishToDeadLetterTopicOnItsPartition() {
        // given
        CommonErrorHandler handler = tested.receiptJobErrorHandler(kafkaTemplate);
        ConsumerRecord<String, String> job = new ConsumerRecord<>("ride-receipts", 2, 41L, null, PAYLOAD);
        Exception failure = new ListenerExecutionFailedException(
                "listener failed", new DataAccessResourceFailureException("database down")
        );
        givenDeadLetterTopicHasPartition(2);
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(null));

        // when
        List<Boolean> handled = new ArrayList<>();
        KafkaUtils.setConsumerGroupId("receipt-service");
        try {
            for (int delivery = 1; delivery <= 4; delivery++) {
                handled.add(handler.handleOne(failure, job, consumer, container));
            }
        } finally {
            KafkaUtils.clearConsumerGroupId();
        }

        // then - the first delivery and three retries, the last one recovered by publishing the dead letter
        assertThat(handled).containsExactly(false, false, false, true);
        verify(kafkaTemplate).send(deadLetter.capture());
        assertThat(deadLetter.getValue().topic()).isEqualTo("ride-receipts-dlt");
        assertThat(deadLetter.getValue().partition()).isEqualTo(2);
        assertThat(deadLetter.getValue().value()).isEqualTo(PAYLOAD);
    }

    @Test
    @DisplayName("UT receiptJobErrorHandler() when a job fails fewer times than the retries should not publish a dead letter")
    void receiptJobErrorHandler_whenJobFailsFewerTimesThanRetries_shouldNotPublishDeadLetter() {
        // given
        CommonErrorHandler handler = tested.receiptJobErrorHandler(kafkaTemplate);
        ConsumerRecord<String, String> job = new ConsumerRecord<>("ride-receipts", 0, 7L, null, PAYLOAD);
        Exception failure = new ListenerExecutionFailedException(
                "listener failed", new DataAccessResourceFailureException("connection reset")
        );

        // when
        boolean handled = handler.handleOne(failure, job, consumer, container);

        // then - left to be redelivered, nothing lost and nothing dead-lettered yet
        assertThat(handled).isFalse();
        verify(kafkaTemplate, never()).send(any(ProducerRecord.class));
    }

    /**
     * The recoverer checks that the partition it keeps exists on the dead letter topic before publishing to it.
     */
    private void givenDeadLetterTopicHasPartition(int partition) {
        List<PartitionInfo> partitions = List.of(new PartitionInfo("ride-receipts-dlt", partition, null, null, null));
        lenient().when(consumer.partitionsFor(eq("ride-receipts-dlt"), any(Duration.class))).thenReturn(partitions);
        lenient().when(consumer.partitionsFor(eq("ride-receipts-dlt"))).thenReturn(partitions);
    }
}