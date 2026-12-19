package ma.sinistrepro.contratevent.police;

import java.util.UUID;
import ma.sinistrepro.contratevent.commun.EnvelopeEvenement;
import ma.sinistrepro.contratevent.commun.SinistrePayload;

/** sinistre.police.validee: the policy is active and covers the claim. */
public record SinistrePoliceValideeEvent(
        UUID eventId,
        int eventVersion,
        String occurredAt,
        String correlationId,
        UUID causationId,
        SinistrePayload sinistre) implements EnvelopeEvenement {

    public static final String TOPIC = "sinistre.police.validee";

    /** Derived event: keeps the correlationId of its source, whose eventId becomes the causationId. */
    public static SinistrePoliceValideeEvent depuis(EnvelopeEvenement source, SinistrePayload sinistre) {
        return new SinistrePoliceValideeEvent(EnvelopeEvenement.occurrence(), VERSION, EnvelopeEvenement.maintenant(),
                source.correlationId(), source.eventId(), sinistre);
    }
}
