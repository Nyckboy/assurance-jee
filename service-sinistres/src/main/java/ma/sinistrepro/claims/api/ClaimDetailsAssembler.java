package ma.sinistrepro.claims.api;

import feign.FeignException;
import java.util.List;
import ma.sinistrepro.claims.client.PolicyClient;
import ma.sinistrepro.claims.client.PolicyResponse;
import ma.sinistrepro.claims.exception.PolicyServiceUnavailableException;
import ma.sinistrepro.claims.service.ClaimService;
import ma.sinistrepro.claims.service.ExpertiseService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

// Builds the enriched view of a claim. A missing policy degrades the answer, it never fails it.
@Component
public class ClaimDetailsAssembler {

    private static final Logger LOGGER = LoggerFactory.getLogger(ClaimDetailsAssembler.class);

    private final ClaimService claimService;
    private final ExpertiseService expertiseService;
    private final PolicyClient policyClient;

    public ClaimDetailsAssembler(ClaimService claimService, ExpertiseService expertiseService,
                                 PolicyClient policyClient) {
        this.claimService = claimService;
        this.expertiseService = expertiseService;
        this.policyClient = policyClient;
    }

    ClaimDetailsResponse assemble(Long claimId) {
        ClaimResponse claim = ClaimResponse.from(claimService.getClaimById(claimId));
        List<ExpertiseResponse> expertises = expertiseService.getExpertisesByClaimId(claimId).stream()
                .map(ExpertiseResponse::from).toList();
        try {
            PolicyResponse policy = policyClient.getPolicy(claim.policyId());
            return new ClaimDetailsResponse(claim, expertises, policy, true, List.of());
        } catch (FeignException.NotFound exception) {
            return incomplete(claim, expertises, "La police " + claim.policyId() + " n'existe plus.");
        } catch (PolicyServiceUnavailableException | FeignException exception) {
            LOGGER.warn("Claim {} returned without its policy", claimId, exception);
            return incomplete(claim, expertises, "service-polices est indisponible : police non incluse.");
        }
    }

    private static ClaimDetailsResponse incomplete(ClaimResponse claim, List<ExpertiseResponse> expertises,
                                                   String warning) {
        return new ClaimDetailsResponse(claim, expertises, null, false, List.of(warning));
    }
}
