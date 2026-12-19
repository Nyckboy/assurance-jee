package ma.sinistrepro.contratevent.indemnite;

import java.util.UUID;
import ma.sinistrepro.contratevent.commun.EnvelopeEvenement;
import ma.sinistrepro.contratevent.commun.SinistrePayload;

/** sinistre.provision.refusee: the fund cannot cover the claim. */
public record SinistreProvisionRefuseeEvent(
        UUID eventId,
        int eventVersion,
        String occurredAt,
        String correlationId,
        UUID causationId,
        SinistrePayload sinistre,
        String motif) implements EnvelopeEvenement {

    public static final String TOPIC = "sinistre.provision.refusee";

    /** Derived event: keeps the correlationId of its source, whose eventId becomes the causationId. */
    public static SinistreProvisionRefuseeEvent depuis(EnvelopeEvenement source, SinistrePayload sinistre, String motif) {
        return new SinistreProvisionRefuseeEvent(EnvelopeEvenement.occurrence(), VERSION, EnvelopeEvenement.maintenant(),
                source.correlationId(), source.eventId(), sinistre, motif);
    }
}
