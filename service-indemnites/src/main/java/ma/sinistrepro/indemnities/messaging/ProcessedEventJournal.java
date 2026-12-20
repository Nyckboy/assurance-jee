package ma.sinistrepro.indemnities.messaging;

import ma.sinistrepro.indemnities.entity.messaging.ProcessedEvent;
import ma.sinistrepro.indemnities.repository.messaging.ProcessedEventRepository;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Inbox guard: Kafka may deliver an event several times, its effect must happen once.
 *
 * <p>Called first by every handler, in the transaction of the effect: if the effect fails, the mark is rolled back
 * with it and the message can be retried.
 */
@Component
public class ProcessedEventJournal {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProcessedEventJournal.class);

    private final ProcessedEventRepository processedEvents;

    public ProcessedEventJournal(ProcessedEventRepository processedEvents) {
        this.processedEvents = processedEvents;
    }

    /** Returns false when the event was already processed: the caller then stops, without an exception. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markProcessed(UUID eventId) {
        if (eventId == null) {
            // Message older than the eventId field: the business checks of the handler are its only guard.
            return true;
        }
        if (processedEvents.existsById(eventId)) {
            LOGGER.info("Event {} already processed (déjà traité): ignored", eventId);
            return false;
        }
        // Flushed now: if two copies arrive together, the primary key stops the second one before its effect.
        processedEvents.saveAndFlush(new ProcessedEvent(eventId, Instant.now()));
        return true;
    }
}
