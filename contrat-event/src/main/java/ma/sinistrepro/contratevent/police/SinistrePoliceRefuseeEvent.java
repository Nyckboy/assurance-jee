package ma.sinistrepro.contratevent.police;

import java.util.UUID;
import ma.sinistrepro.contratevent.commun.EnvelopeEvenement;
import ma.sinistrepro.contratevent.commun.SinistrePayload;

/** sinistre.police.refusee: the policy does not cover the claim. */
public record SinistrePoliceRefuseeEvent(
        UUID eventId,
        int eventVersion,
        String occurredAt,
        String correlationId,
        UUID causationId,
        SinistrePayload sinistre,
        String motif) implements EnvelopeEvenement {

    public static final String TOPIC = "sinistre.police.refusee";

    /** Derived event: keeps the correlationId of its source, whose eventId becomes the causationId. */
    public static SinistrePoliceRefuseeEvent depuis(EnvelopeEvenement source, SinistrePayload sinistre, String motif) {
        return new SinistrePoliceRefuseeEvent(EnvelopeEvenement.occurrence(), VERSION, EnvelopeEvenement.maintenant(),
                source.correlationId(), source.eventId(), sinistre, motif);
    }
}
