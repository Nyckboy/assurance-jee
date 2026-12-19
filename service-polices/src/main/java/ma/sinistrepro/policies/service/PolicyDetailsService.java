package ma.sinistrepro.policies.service;

import feign.FeignException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import ma.sinistrepro.policies.api.PolicyDetailsResponse;
import ma.sinistrepro.policies.api.PolicyDetailsResponse.ClaimDetails;
import ma.sinistrepro.policies.api.PolicyResponse;
import ma.sinistrepro.policies.client.ClaimClient;
import ma.sinistrepro.policies.client.ClaimSummary;
import ma.sinistrepro.policies.client.IndemnityClient;
import ma.sinistrepro.policies.client.IndemnitySummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Aggregates a policy with the claims and indemnities owned by the other services.
 * A remote failure degrades the answer (with a warning), it never fails it.
 */
@Service
public class PolicyDetailsService {

    private static final Logger log = LoggerFactory.getLogger(PolicyDetailsService.class);

    private final PolicyService policyService;
    private final ClaimClient claimClient;
    private final IndemnityClient indemnityClient;

    public PolicyDetailsService(PolicyService policyService, ClaimClient claimClient,
                                IndemnityClient indemnityClient) {
        this.policyService = policyService;
        this.claimClient = claimClient;
        this.indemnityClient = indemnityClient;
    }

    public PolicyDetailsResponse findDetails(Long policyId) {
        PolicyResponse policy = policyService.findPolicy(policyId);

        List<ClaimSummary> claims;
        try {
            claims = claimClient.findByPolicy(policyId);
        } catch (RemoteServiceUnavailableException | FeignException exception) {
            log.warn("Policy {} returned without its claims", policyId, exception);
            return new PolicyDetailsResponse(policy, List.of(), null, false,
                    List.of("service-sinistres est indisponible : sinistres et indemnités non inclus."));
        }

        List<String> warnings = new ArrayList<>();
        Map<Long, IndemnitySummary> indemnities = Map.of();
        if (!claims.isEmpty()) {
            try {
                indemnities = indemnityClient.findByClaims(claims.stream().map(ClaimSummary::id).toList()).stream()
                        .collect(Collectors.toMap(IndemnitySummary::claimId, Function.identity()));
            } catch (RemoteServiceUnavailableException | FeignException exception) {
                log.warn("Policy {} returned without its indemnities", policyId, exception);
                warnings.add("service-indemnites est indisponible : indemnités non incluses.");
            }
        }

        boolean complete = warnings.isEmpty();
        return new PolicyDetailsResponse(policy, toDetails(claims, indemnities),
                complete ? totalPaid(indemnities) : null, complete, warnings);
    }

    private static List<ClaimDetails> toDetails(List<ClaimSummary> claims, Map<Long, IndemnitySummary> indemnities) {
        return claims.stream()
                .map(claim -> new ClaimDetails(claim.id(), claim.dateSinistre(), claim.type(), claim.montantDeclare(),
                        claim.montantRetenu(), claim.statut(), claim.motifRefus(), indemnities.get(claim.id())))
                .toList();
    }

    private static BigDecimal totalPaid(Map<Long, IndemnitySummary> indemnities) {
        return indemnities.values().stream()
                .filter(indemnity -> "PAYEE".equals(indemnity.statut()))
                .map(IndemnitySummary::montantCalcule)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
