package ma.sinistrepro.policies.client;

import java.math.BigDecimal;
import java.time.LocalDate;

// What this service reads from GET /api/claims?policyId= of service-sinistres.
public record ClaimSummary(
        Long id,
        LocalDate dateSinistre,
        String type,
        BigDecimal montantDeclare,
        BigDecimal montantRetenu,
        String statut,
        String motifRefus) {
}
