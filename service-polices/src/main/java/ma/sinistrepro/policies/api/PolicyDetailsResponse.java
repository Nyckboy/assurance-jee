package ma.sinistrepro.policies.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import ma.sinistrepro.policies.client.IndemnitySummary;

/**
 * Composed view of a policy: the policy (local), its claims (service-sinistres) and their indemnities
 * (service-indemnites), both read through Feign.
 *
 * <p>When a remote service is unavailable the rest is still returned: complet is false, avertissements says what
 * is missing, and totalIndemnise is null because it cannot be known.
 */
public record PolicyDetailsResponse(
        PolicyResponse police,
        List<ClaimDetails> sinistres,
        BigDecimal totalIndemnise,
        boolean complet,
        List<String> avertissements) {

    public record ClaimDetails(
            Long id,
            LocalDate dateSinistre,
            String type,
            BigDecimal montantDeclare,
            BigDecimal montantRetenu,
            String statut,
            String motifRefus,
            IndemnitySummary indemnite) {
    }
}
