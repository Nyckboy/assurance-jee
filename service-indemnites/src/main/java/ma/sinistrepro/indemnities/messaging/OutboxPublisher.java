package ma.sinistrepro.indemnities.messaging;

import ma.sinistrepro.indemnities.entity.messaging.OutboxEvent;
import ma.sinistrepro.indemnities.repository.messaging.OutboxEventRepository;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import ma.sinistrepro.contratevent.commun.EnvelopeEvenement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * The only way to publish an event from this service.
 *
 * <ol>
 *   <li>In the caller's transaction: the event is serialized and written to outbox_event.</li>
 *   <li>After the commit: it is sent once, in the background, so the caller never waits for Kafka.</li>
 *   <li>If that fails, the row stays pending and OutboxRelay sends it later.</li>
 * </ol>
 */
@Component
public class OutboxPublisher {

    private static final Logger LOGGER = LoggerFactory.getLogger(OutboxPublisher.class);

    private final OutboxEventRepository outbox;
    private final OutboxSender sender;
    private final JsonMapper jsonMapper;
    private final Duration minAge;
    // A single thread keeps the events in the order of the commits.
    private final ExecutorService executor =
            Executors.newSingleThreadExecutor(Thread.ofPlatform().name("outbox-send").daemon().factory());

    public OutboxPublisher(OutboxEventRepository outbox, OutboxSender sender, JsonMapper jsonMapper,
                           @Value("${outbox.relay.min-age:15s}") Duration minAge) {
        this.outbox = outbox;
        this.sender = sender;
        this.jsonMapper = jsonMapper;
        this.minAge = minAge;
    }

    /** Publishes a saga event. The key is the claim: its events stay in order within a topic. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void publish(String topic, EnvelopeEvenement event) {
        publish(topic, event.sinistre().id(), event.eventId(), event);
    }

    /** MANDATORY: outside a transaction, the row could exist without the change it announces, or the reverse. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void publish(String topic, Long key, UUID eventId, Object event) {
        OutboxEvent row = outbox.save(new OutboxEvent(eventId, key.toString(), topic,
                jsonMapper.writeValueAsString(event), Instant.now()));
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    executor.execute(() -> sendNow(row));
                } catch (RejectedExecutionException stopping) {
                    LOGGER.warn("Stopping: event {} stays in the outbox", row.getEventId());
                }
            }
        });
    }

    private void sendNow(OutboxEvent row) {
        // It waited too long behind others (Kafka down): the relay is in charge of it now.
        if (row.getCreeLe().isBefore(Instant.now().minus(minAge))) {
            return;
        }
        sender.send(row).whenComplete((sent, error) -> {
            if (error != null) {
                LOGGER.warn("{} not sent for key {} (eventId={}): it stays in the outbox, the relay will retry. Cause: {}",
                        row.getTopic(), row.getClePartition(), row.getEventId(),
                        NestedExceptionUtils.getMostSpecificCause(error).getMessage());
            }
        });
    }

    @PreDestroy
    void stop() {
        executor.shutdownNow();
    }
}
