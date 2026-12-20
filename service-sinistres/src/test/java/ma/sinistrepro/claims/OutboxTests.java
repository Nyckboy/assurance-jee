package ma.sinistrepro.claims;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import ma.sinistrepro.claims.domain.messaging.OutboxEvent;
import ma.sinistrepro.claims.event.OutboxPublisher;
import ma.sinistrepro.claims.repository.ClaimFileRepository;
import ma.sinistrepro.claims.repository.messaging.OutboxEventRepository;
import ma.sinistrepro.claims.service.ClaimSagaService;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/** Outbox of TP V8.1: written with the claim, sent after the commit, recovered by the relay. */
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "outbox.relay.period=500ms",
        "outbox.relay.min-age=10s"
})
@EmbeddedKafka(
        // Small files: the default ones reserve about 1 GB per test class.
        brokerProperties = {"offsets.topic.num.partitions=1", "log.index.size.max.bytes=1048576"},
        partitions = 3, bootstrapServersProperty = "spring.kafka.bootstrap-servers", topics = "sinistre.cree")
class OutboxTests {

    private static final String TOPIC = "sinistre.cree";

    @Autowired
    private EmbeddedKafkaBroker broker;

    @Autowired
    private ClaimSagaService sagaService;

    @Autowired
    private OutboxPublisher publisher;

    @Autowired
    private ClaimFileRepository claims;

    @Autowired
    private OutboxEventRepository outbox;

    @Autowired
    private TransactionTemplate transaction;

    @Test
    void eventIsStoredWithTheClaimThenMarkedSentWithTheSamePayload() {
        Long claimId = start().getId();

        OutboxEvent row = await().atMost(Duration.ofSeconds(10)).until(() -> rowOf(claimId),
                found -> found.getStatut() == OutboxEvent.SENT);
        assertThat(row.getTopic()).isEqualTo(TOPIC);
        assertThat(row.getEnvoyeLe()).isAfterOrEqualTo(row.getCreeLe());
        assertThat(messages(row.getClePartition())).containsExactly(row.getPayload());
        assertThat(row.getPayload()).contains(row.getEventId().toString());
    }

    @Test
    void rollbackLeavesNeitherClaimNorEvent() {
        long claimsBefore = claims.count();
        long eventsBefore = outbox.count();

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            start();
            assertThat(outbox.count()).isEqualTo(eventsBefore + 1);
            throw new IllegalStateException("on purpose");
        })).hasMessage("on purpose");

        assertThat(claims.count()).isEqualTo(claimsBefore);
        assertThat(outbox.count()).isEqualTo(eventsBefore);
    }

    @Test
    void publishingOutsideATransactionIsRejected() {
        assertThatThrownBy(() -> publisher.publish(TOPIC, 1L, UUID.randomUUID(), "event"))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void relaySendsOnlyTheRowsOldEnough() throws Exception {
        OutboxEvent abandoned = outbox.save(new OutboxEvent(UUID.randomUUID(), "9001", TOPIC, "{\"n\":1}",
                Instant.now().minusSeconds(60)));
        OutboxEvent inFlight = outbox.save(new OutboxEvent(UUID.randomUUID(), "9002", TOPIC, "{\"n\":2}",
                Instant.now()));

        await().atMost(Duration.ofSeconds(8)).until(() ->
                outbox.findById(abandoned.getId()).orElseThrow().getStatut() == OutboxEvent.SENT);
        assertThat(outbox.findById(inFlight.getId()).orElseThrow().getStatut()).isEqualTo(OutboxEvent.PENDING);
        Thread.sleep(1500);
        assertThat(messages("9001")).as("sent once").containsExactly("{\"n\":1}");
    }

    private ma.sinistrepro.claims.domain.ClaimFile start() {
        return sagaService.start(3L, LocalDate.of(2026, 11, 1), "COLLISION", new BigDecimal("4200.00"), null).claim();
    }

    private OutboxEvent rowOf(Long claimId) {
        return outbox.findAll().stream().filter(row -> row.getClePartition().equals(claimId.toString()))
                .findFirst().orElseThrow();
    }

    /** Reads the topic up to its current end, without a consumer group: no wait, no timeout. */
    private List<String> messages(String key) {
        var properties = KafkaTestUtils.consumerProps(broker, "outbox-" + UUID.randomUUID(), false);
        List<String> values = new ArrayList<>();
        try (var consumer = new KafkaConsumer<>(properties, new StringDeserializer(), new StringDeserializer())) {
            List<TopicPartition> partitions = consumer.partitionsFor(TOPIC).stream()
                    .map(info -> new TopicPartition(TOPIC, info.partition())).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            var end = consumer.endOffsets(partitions);
            while (partitions.stream().anyMatch(partition -> consumer.position(partition) < end.get(partition))) {
                consumer.poll(Duration.ofMillis(300)).forEach(message -> {
                    if (key.equals(message.key())) {
                        values.add(message.value());
                    }
                });
            }
        }
        return values;
    }
}
