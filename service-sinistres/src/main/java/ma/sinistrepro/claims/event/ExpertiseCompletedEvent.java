package ma.sinistrepro.claims.event;

import java.util.UUID;

// Contract consumed by service-indemnites.
public record ExpertiseCompletedEvent(UUID eventId, Long claimId) {

    public static final String TOPIC = "expertise-completed";
}
