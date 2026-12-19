package ma.sinistrepro.claims.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import ma.sinistrepro.claims.domain.ClaimFile;
import ma.sinistrepro.claims.domain.ClaimStatus;

// Contract read through Feign by service-indemnites (GET /api/claims/{id}) and service-polices
// (GET /api/claims?policyId=): keep the field names.
public record ClaimResponse(
        Long id,
        Long policyId,
        String souscripteurEmail,
        LocalDate dateSinistre,
        String type,
        BigDecimal montantDeclare,
        BigDecimal montantRetenu,
        ClaimStatus statut,
        String motifRefus) {

    static ClaimResponse from(ClaimFile claim) {
        return new ClaimResponse(claim.getId(), claim.getPolicyId(), claim.getSouscripteurEmail(),
                claim.getDateSinistre(), claim.getType(), claim.getMontantDeclare(), claim.getMontantRetenu(),
                claim.getStatut(), claim.getMotifRefus());
    }
}
