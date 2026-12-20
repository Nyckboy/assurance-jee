package ma.sinistrepro.contratevent.sinistre;

import java.util.UUID;
import ma.sinistrepro.contratevent.commun.EnvelopeEvenement;
import ma.sinistrepro.contratevent.commun.SinistrePayload;

/** sinistre.confirme: the claim is confirmed (DECLARE). */
public record SinistreConfirmeEvent(
        UUID eventId,
        int eventVersion,
        String occurredAt,
        String correlationId,
        UUID causationId,
        SinistrePayload sinistre) implements EnvelopeEvenement {

    public static final String TOPIC = "sinistre.confirme";

    /** Derived event: keeps the correlationId of its source, whose eventId becomes the causationId. */
    public static SinistreConfirmeEvent depuis(EnvelopeEvenement source, SinistrePayload sinistre) {
        return new SinistreConfirmeEvent(EnvelopeEvenement.occurrence(), VERSION, EnvelopeEvenement.maintenant(),
                source.correlationId(), source.eventId(), sinistre);
    }
}
