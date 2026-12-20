package ma.sinistrepro.indemnities.messaging;

import ma.sinistrepro.indemnities.entity.messaging.OutboxEvent;
import ma.sinistrepro.indemnities.repository.messaging.OutboxEventRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletionException;
import org.apache.kafka.common.errors.RetriableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Safety net of the outbox: sends the rows whose immediate send failed, or that a stopped service left behind.
 *
 * <p>Only rows older than {@code outbox.relay.min-age} are taken, so an event still being sent is not sent twice.
 * Sending a row again is harmless: its eventId does not change, and consumers ignore an event already processed.
 */
@Component
public class OutboxRelay {

    private static final Logger LOGGER = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxEventRepository outbox;
    private final OutboxSender sender;
    private final Duration minAge;

    public OutboxRelay(OutboxEventRepository outbox, OutboxSender sender,
                       @Value("${outbox.relay.min-age:15s}") Duration minAge) {
        this.outbox = outbox;
        this.sender = sender;
        this.minAge = minAge;
    }

    @Scheduled(fixedDelayString = "${outbox.relay.period:15s}")
    public void sendPending() {
        List<OutboxEvent> rows = outbox.findTop100ByStatutAndCreeLeBeforeOrderById(OutboxEvent.PENDING,
                Instant.now().minus(minAge));
        for (OutboxEvent row : rows) {
            try {
                sender.send(row).join();
                LOGGER.info("Outbox relay: {} recovered for key {} (eventId={})", row.getTopic(),
                        row.getClePartition(), row.getEventId());
            } catch (CompletionException exception) {
                Throwable cause = NestedExceptionUtils.getMostSpecificCause(exception);
                if (cause instanceof RetriableException) {
                    LOGGER.warn("Outbox relay: Kafka is unreachable, the pending events will be retried ({})",
                            cause.getMessage());
                    return;
                }
                // A fault of this row only, such as an event too large: the next ones can still be sent.
                LOGGER.error("Outbox relay: {} for key {} (eventId={}) cannot be sent", row.getTopic(),
                        row.getClePartition(), row.getEventId(), cause);
            }
        }
    }
}
