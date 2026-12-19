package ma.sinistrepro.claims.client;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

// What this service reads from GET /api/policies/{policyId} of service-polices.
public record PolicyResponse(
        Long id,
        String souscripteurEmail,
        String typeCouverture,
        BigDecimal montantCouvert,
        BigDecimal prime,
        LocalDate dateEffet,
        String statut,
        List<Guarantee> guarantees) {

    public record Guarantee(Long id, String libelle, BigDecimal plafond, BigDecimal franchise) {
    }
}
