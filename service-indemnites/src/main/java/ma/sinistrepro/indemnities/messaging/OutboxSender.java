package ma.sinistrepro.indemnities.messaging;

import ma.sinistrepro.indemnities.entity.messaging.OutboxEvent;
import ma.sinistrepro.indemnities.repository.messaging.OutboxEventRepository;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/** Sends an outbox row to Kafka as it was stored, and marks it sent only once the broker has acknowledged it. */
@Component
public class OutboxSender {

    private static final Logger LOGGER = LoggerFactory.getLogger(OutboxSender.class);

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final OutboxEventRepository outbox;

    public OutboxSender(KafkaTemplate<String, String> kafkaTemplate, OutboxEventRepository outbox) {
        this.kafkaTemplate = kafkaTemplate;
        this.outbox = outbox;
    }

    /** The result fails when the event was not acknowledged: its row then stays pending. */
    public CompletableFuture<Void> send(OutboxEvent row) {
        try {
            return kafkaTemplate.send(row.getTopic(), row.getClePartition(), row.getPayload()).thenAccept(result -> {
                outbox.markSent(row.getId(), Instant.now());
                LOGGER.info("Published {} for key {} (eventId={})", row.getTopic(), row.getClePartition(),
                        row.getEventId());
            });
        } catch (RuntimeException exception) {
            return CompletableFuture.failedFuture(exception);
        }
    }
}
