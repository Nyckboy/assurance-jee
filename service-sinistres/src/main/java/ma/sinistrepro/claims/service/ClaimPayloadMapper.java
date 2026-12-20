package ma.sinistrepro.claims.service;

import ma.sinistrepro.claims.domain.ClaimFile;
import ma.sinistrepro.contratevent.commun.SinistrePayload;
import org.springframework.stereotype.Component;

// The only place in the project where a ClaimFile entity becomes a SinistrePayload.
@Component
class ClaimPayloadMapper {

    SinistrePayload toPayload(ClaimFile claim) {
        // plafond, franchise and montantProvision belong to other services, which add them along the way.
        return new SinistrePayload(claim.getId(), claim.getPolicyId(), claim.getSouscripteurEmail(),
                claim.getDateDeclaration(), claim.getDateSinistre(), claim.getType(), claim.getMontantDeclare(),
                null, null, null, claim.getStatut().name());
    }

    // The process a claim belongs to: its idempotency key, or its id when it was created without one.
    String correlationId(ClaimFile claim) {
        return claim.getIdempotencyKey() != null ? claim.getIdempotencyKey() : "sinistre-" + claim.getId();
    }
}
