package ma.sinistrepro.indemnities.dto;

import ma.sinistrepro.indemnities.enums.ProvisionStatus;

import java.math.BigDecimal;
import java.time.Instant;

public record ProvisionResponse(
        Long id,
        Long claimId,
        BigDecimal montant,
        ProvisionStatus statut,
        Instant createdAt) {
}
