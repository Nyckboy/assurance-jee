package ma.sinistrepro.contratevent.sinistre;

import java.util.UUID;
import ma.sinistrepro.contratevent.commun.EnvelopeEvenement;
import ma.sinistrepro.contratevent.commun.SinistrePayload;

/** sinistre.cree: a claim was recorded, its policy is not checked yet. */
public record SinistreCreeEvent(
        UUID eventId,
        int eventVersion,
        String occurredAt,
        String correlationId,
        UUID causationId,
        SinistrePayload sinistre) implements EnvelopeEvenement {

    public static final String TOPIC = "sinistre.cree";

    /** Root event: it starts from a request, not from a received message. */
    public static SinistreCreeEvent racine(String correlationId, SinistrePayload sinistre) {
        return new SinistreCreeEvent(EnvelopeEvenement.occurrence(), VERSION, EnvelopeEvenement.maintenant(),
                correlationId, null, sinistre);
    }
}
