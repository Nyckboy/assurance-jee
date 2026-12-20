
package ma.sinistrepro.claims.event;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

// Event payload for the claim-declared Kafka topic.
// The schema must be agreed with service-polices consumers.
public record ClaimDeclaredEvent(
    UUID eventId,
    Long claimId,
    Long policyId,
    String souscripteurEmail,
    LocalDate dateSinistre,
    String type,
    BigDecimal montantDeclare
) {

    public static final String TOPIC = "claim-declared";
}
