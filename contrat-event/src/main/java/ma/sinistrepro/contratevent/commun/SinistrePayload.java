package ma.sinistrepro.contratevent.commun;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Snapshot of a claim, the same in the seven events. Each service adds only what it owns:
 *
 * <ul>
 *   <li>service-sinistres: id, policyId, dateDeclaration, dateSinistre, type, montantDeclare (sinistre.cree)
 *       and statut (at each transition)</li>
 *   <li>service-polices: souscripteurEmail, plafond, franchise (sinistre.police.validee)</li>
 *   <li>service-indemnites: montantProvision (sinistre.provision.reservee)</li>
 * </ul>
 *
 * Fields not filled in yet are null. A payload never changes: each addition produces a new copy.
 */
public record SinistrePayload(
        Long id,
        Long policyId,
        String souscripteurEmail,
        Instant dateDeclaration,
        LocalDate dateSinistre,
        String type,
        BigDecimal montantDeclare,
        BigDecimal plafond,
        BigDecimal franchise,
        BigDecimal montantProvision,
        String statut) {

    public SinistrePayload avecPolice(String email, BigDecimal plafondGarantie, BigDecimal franchiseGarantie) {
        return new SinistrePayload(id, policyId, email, dateDeclaration, dateSinistre, type, montantDeclare,
                plafondGarantie, franchiseGarantie, montantProvision, statut);
    }

    public SinistrePayload avecProvision(BigDecimal montant) {
        return new SinistrePayload(id, policyId, souscripteurEmail, dateDeclaration, dateSinistre, type,
                montantDeclare, plafond, franchise, montant, statut);
    }

    public SinistrePayload avecStatut(String nouveauStatut) {
        return new SinistrePayload(id, policyId, souscripteurEmail, dateDeclaration, dateSinistre, type,
                montantDeclare, plafond, franchise, montantProvision, nouveauStatut);
    }
}
