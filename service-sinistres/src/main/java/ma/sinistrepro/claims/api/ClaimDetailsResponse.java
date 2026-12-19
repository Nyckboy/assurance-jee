package ma.sinistrepro.claims.api;

import java.util.List;
import ma.sinistrepro.claims.client.PolicyResponse;

/**
 * Composed view of a claim: the claim and its expertises (local) with its policy (service-polices, through Feign).
 * When the policy cannot be read, police is null, complet is false and avertissements says why.
 */
public record ClaimDetailsResponse(
        ClaimResponse sinistre,
        List<ExpertiseResponse> expertises,
        PolicyResponse police,
        boolean complet,
        List<String> avertissements) {
}
