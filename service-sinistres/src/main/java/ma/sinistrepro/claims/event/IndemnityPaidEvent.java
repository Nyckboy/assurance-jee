
package ma.sinistrepro.claims.event;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record IndemnityPaidEvent(
        UUID eventId,
        Long indemnityId,
        Long claimId,
        Long policyId,
        BigDecimal montantCalcule,
        LocalDate dateVirement
) {
}
