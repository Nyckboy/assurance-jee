package ma.sinistrepro.contratevent.sinistre;

import java.util.UUID;
import ma.sinistrepro.contratevent.commun.EnvelopeEvenement;
import ma.sinistrepro.contratevent.commun.SinistrePayload;

/** sinistre.annule: the claim is cancelled or refused: whatever was done for it must be undone. */
public record SinistreAnnuleEvent(
        UUID eventId,
        int eventVersion,
        String occurredAt,
        String correlationId,
        UUID causationId,
        SinistrePayload sinistre,
        String motif) implements EnvelopeEvenement {

    public static final String TOPIC = "sinistre.annule";

    /** Root event: it starts from a request, not from a received message. */
    public static SinistreAnnuleEvent racine(String correlationId, SinistrePayload sinistre, String motif) {
        return new SinistreAnnuleEvent(EnvelopeEvenement.occurrence(), VERSION, EnvelopeEvenement.maintenant(),
                correlationId, null, sinistre, motif);
    }

    /** Derived event: keeps the correlationId of its source, whose eventId becomes the causationId. */
    public static SinistreAnnuleEvent depuis(EnvelopeEvenement source, SinistrePayload sinistre, String motif) {
        return new SinistreAnnuleEvent(EnvelopeEvenement.occurrence(), VERSION, EnvelopeEvenement.maintenant(),
                source.correlationId(), source.eventId(), sinistre, motif);
    }
}
