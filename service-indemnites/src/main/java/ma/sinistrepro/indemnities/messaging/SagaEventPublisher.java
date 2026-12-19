package ma.sinistrepro.indemnities.messaging;

import ma.sinistrepro.contratevent.commun.EnvelopeEvenement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.json.JsonMapper;

/**
 * Publishes the saga events after the commit: a rolled-back change is never announced.
 *
 * <p>If Kafka is down at that moment, the change is saved but its event is lost. The error is logged
 * (limit of publishing after commit, which a transactional outbox removes).
 */
@Component
public class SagaEventPublisher {

    private static final Logger LOGGER = LoggerFactory.getLogger(SagaEventPublisher.class);

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final JsonMapper jsonMapper;

    public SagaEventPublisher(KafkaTemplate<String, String> kafkaTemplate, JsonMapper jsonMapper) {
        this.kafkaTemplate = kafkaTemplate;
        this.jsonMapper = jsonMapper;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void publish(SagaMessage message) {
        EnvelopeEvenement event = message.event();
        // The key is the claim: its events stay in order within a topic.
        String key = event.sinistre().id().toString();
        try {
            kafkaTemplate.send(message.topic(), key, jsonMapper.writeValueAsString(event)).whenComplete((result, error) -> {
                if (error != null) {
                    logLost(message, error);
                } else {
                    LOGGER.info("Published {} for claim {} (eventId={}, causationId={})", message.topic(), key,
                            event.eventId(), event.causationId());
                }
            });
        } catch (RuntimeException exception) {
            logLost(message, exception);
        }
    }

    private static void logLost(SagaMessage message, Throwable error) {
        LOGGER.error("Event lost: {} for claim {} (eventId={}) could not be published", message.topic(),
                message.event().sinistre().id(), message.event().eventId(), error);
    }
}
