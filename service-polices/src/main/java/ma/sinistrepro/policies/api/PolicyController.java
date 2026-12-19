package ma.sinistrepro.policies.api;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import ma.sinistrepro.policies.service.PolicyCreation;
import ma.sinistrepro.policies.service.PolicyDetailsService;
import ma.sinistrepro.policies.service.PolicyService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/policies")
public class PolicyController {

    private final PolicyService policyService;
    private final PolicyDetailsService policyDetailsService;

    public PolicyController(PolicyService policyService, PolicyDetailsService policyDetailsService) {
        this.policyService = policyService;
        this.policyDetailsService = policyDetailsService;
    }

    // With an Idempotency-Key, sending the same request again returns 200 and the policy already created.
    @PostMapping
    public ResponseEntity<PolicyResponse> createPolicy(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody PolicyRequest request) {
        PolicyCreation creation;
        try {
            creation = policyService.createPolicy(request, idempotencyKey);
        } catch (DataIntegrityViolationException exception) {
            // Two requests with the same new key at the same time: the unique key stopped this one.
            // Trying again finds the policy created by the other.
            creation = policyService.createPolicy(request, idempotencyKey);
        }
        return ResponseEntity.status(creation.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .location(URI.create("/api/policies/" + creation.policy().id()))
                .body(creation.policy());
    }

    @GetMapping
    public List<PolicyResponse> findAllPolicies() {
        return policyService.findAllPolicies();
    }

    @GetMapping("/{policyId}")
    public PolicyResponse findPolicy(@PathVariable Long policyId) {
        return policyService.findPolicy(policyId);
    }

    // The policy with its claims (service-sinistres) and their indemnities (service-indemnites).
    @GetMapping("/{policyId}/details")
    public PolicyDetailsResponse findPolicyDetails(@PathVariable Long policyId) {
        return policyDetailsService.findDetails(policyId);
    }

    @PutMapping("/{policyId}")
    public PolicyResponse updatePolicy(@PathVariable Long policyId, @Valid @RequestBody PolicyRequest request) {
        return policyService.updatePolicy(policyId, request);
    }

    @DeleteMapping("/{policyId}")
    public ResponseEntity<Void> deletePolicy(@PathVariable Long policyId) {
        policyService.deletePolicy(policyId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{policyId}/guarantees")
    public ResponseEntity<GuaranteeResponse> addGuarantee(@PathVariable Long policyId,
                                                            @Valid @RequestBody GuaranteeRequest request) {
        GuaranteeResponse created = policyService.addGuarantee(policyId, request);
        return ResponseEntity.created(URI.create("/api/policies/" + policyId + "/guarantees/" + created.id()))
                .body(created);
    }

    @PutMapping("/{policyId}/guarantees/{guaranteeId}")
    public GuaranteeResponse updateGuarantee(@PathVariable Long policyId, @PathVariable Long guaranteeId,
                                             @Valid @RequestBody GuaranteeRequest request) {
        return policyService.updateGuarantee(policyId, guaranteeId, request);
    }

    @DeleteMapping("/{policyId}/guarantees/{guaranteeId}")
    public ResponseEntity<Void> deleteGuarantee(@PathVariable Long policyId, @PathVariable Long guaranteeId) {
        policyService.deleteGuarantee(policyId, guaranteeId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{policyId}/coverage")
    public CoverageVerificationResponse verifyCoverage(@PathVariable Long policyId,
                                                       @RequestParam String claimType) {
        return policyService.verifyCoverage(policyId, claimType);
    }

    @GetMapping("/{policyId}/claims")
    public List<PolicyClaimResponse> findPolicyClaims(@PathVariable Long policyId) {
        return policyService.findPolicyClaims(policyId);
    }

    @GetMapping("/{policyId}/premium-adjustments")
    public List<PremiumAdjustmentResponse> findPremiumAdjustments(@PathVariable Long policyId) {
        return policyService.findPremiumAdjustments(policyId);
    }
}
