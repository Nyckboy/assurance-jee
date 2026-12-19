package ma.sinistrepro.policies.client;

import java.math.BigDecimal;
import java.time.LocalDate;

// What this service reads from GET /api/indemnities?claimIds= of service-indemnites.
public record IndemnitySummary(
        Long id,
        Long claimId,
        BigDecimal montantCalcule,
        BigDecimal franchiseAppliquee,
        LocalDate dateVirement,
        String statut) {
}
