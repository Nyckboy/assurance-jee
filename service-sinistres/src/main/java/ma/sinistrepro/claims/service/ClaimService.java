package ma.sinistrepro.claims.service;

import java.util.List;
import ma.sinistrepro.claims.domain.ClaimFile;

public interface ClaimService {

    // Returns all registered claim files.
    List<ClaimFile> getAllClaims();

    // Returns the claims of one policy, most recent first.
    List<ClaimFile> getClaimsByPolicyId(Long policyId);

    // Retrieves a claim by its unique identifier.
    ClaimFile getClaimById(Long id);

    // Creates a claim after validating insurance coverage.
    ClaimFile createClaim(ClaimFile claim);

    // Same, but at most once per idempotency key: a repeated request returns the claim already created.
    ClaimCreation createClaim(ClaimFile claim, String idempotencyKey);

    // Corrects a claim that is still DECLARE. The coverage is verified again; the policy cannot change.
    ClaimFile updateClaim(Long id, ClaimFile changes);

    // Deletes a claim that is still DECLARE.
    void deleteClaim(Long id);

    // Refuses a claim after its expertise (EN_EXPERTISE -> REFUSE).
    ClaimFile refuseClaim(Long id, String motif);
}
