package ma.sinistrepro.contratevent.indemnite;

import java.util.UUID;
import ma.sinistrepro.contratevent.commun.EnvelopeEvenement;
import ma.sinistrepro.contratevent.commun.SinistrePayload;

/** sinistre.provision.reservee: a provision was set aside for the claim. */
public record SinistreProvisionReserveeEvent(
        UUID eventId,
        int eventVersion,
        String occurredAt,
        String correlationId,
        UUID causationId,
        SinistrePayload sinistre,
        Long provisionId) implements EnvelopeEvenement {

    public static final String TOPIC = "sinistre.provision.reservee";

    /** Derived event: keeps the correlationId of its source, whose eventId becomes the causationId. */
    public static SinistreProvisionReserveeEvent depuis(EnvelopeEvenement source, SinistrePayload sinistre, Long provisionId) {
        return new SinistreProvisionReserveeEvent(EnvelopeEvenement.occurrence(), VERSION, EnvelopeEvenement.maintenant(),
                source.correlationId(), source.eventId(), sinistre, provisionId);
    }
}
