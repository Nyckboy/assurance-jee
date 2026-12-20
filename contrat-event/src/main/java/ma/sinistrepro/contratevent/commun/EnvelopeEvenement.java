package ma.sinistrepro.contratevent.commun;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * The five fields at the head of every saga event.
 *
 * <ul>
 *   <li>{@code eventId}: this occurrence</li>
 *   <li>{@code eventVersion}: version of the contract</li>
 *   <li>{@code occurredAt}: UTC, ISO-8601</li>
 *   <li>{@code correlationId}: the process (the claim's idempotency key), the same from one fact to the next</li>
 *   <li>{@code causationId}: eventId of the message that triggered this one, null for a root event</li>
 * </ul>
 */
public interface EnvelopeEvenement {

    int VERSION = 1;

    UUID eventId();

    int eventVersion();

    String occurredAt();

    String correlationId();

    UUID causationId();

    SinistrePayload sinistre();

    static UUID occurrence() {
        return UUID.randomUUID();
    }

    static String maintenant() {
        return Instant.now().truncatedTo(ChronoUnit.MILLIS).toString();
    }
}
