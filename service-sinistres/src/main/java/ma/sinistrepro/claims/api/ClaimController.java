package ma.sinistrepro.claims.api;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import ma.sinistrepro.claims.domain.ClaimFile;
import ma.sinistrepro.claims.service.ClaimCreation;
import ma.sinistrepro.claims.service.ClaimService;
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
@RequestMapping("/api/claims")
public class ClaimController {

    private final ClaimService claimService;
    private final ClaimDetailsAssembler claimDetails;

    public ClaimController(ClaimService claimService, ClaimDetailsAssembler claimDetails) {
        this.claimService = claimService;
        this.claimDetails = claimDetails;
    }

    // Retrieve every registered claim file, or only those of one policy (?policyId=3, read by service-polices).
    @GetMapping
    public List<ClaimResponse> getAllClaims(@RequestParam(required = false) Long policyId) {
        List<ClaimFile> claims = policyId == null
                ? claimService.getAllClaims() : claimService.getClaimsByPolicyId(policyId);
        return claims.stream().map(ClaimResponse::from).toList();
    }

    // Retrieve one claim file by its identifier.
    @GetMapping("/{id}")
    public ClaimResponse getClaimById(@PathVariable Long id) {
        return ClaimResponse.from(claimService.getClaimById(id));
    }

    // Retrieve a claim with its expertises and its policy (read from service-polices).
    @GetMapping("/{id}/details")
    public ClaimDetailsResponse getClaimDetails(@PathVariable Long id) {
        return claimDetails.assemble(id);
    }

    // Create a claim after insurance coverage verification.
    // With an Idempotency-Key, sending the same request again returns 200 and the claim already created.
    @PostMapping
    public ResponseEntity<ClaimResponse> createClaim(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody ClaimRequest request) {
        ClaimCreation creation;
        try {
            creation = claimService.createClaim(request.toClaimFile(), idempotencyKey);
        } catch (DataIntegrityViolationException exception) {
            // Two requests with the same new key at the same time: the unique key stopped this one.
            // Trying again finds the claim created by the other.
            creation = claimService.createClaim(request.toClaimFile(), idempotencyKey);
        }
        return ResponseEntity
                .status(creation.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .location(URI.create("/api/claims/" + creation.claim().getId()))
                .body(ClaimResponse.from(creation.claim()));
    }

    // Correct a claim that has not been assessed yet.
    @PutMapping("/{id}")
    public ClaimResponse updateClaim(@PathVariable Long id, @Valid @RequestBody ClaimRequest request) {
        return ClaimResponse.from(claimService.updateClaim(id, request.toClaimFile()));
    }

    // Delete a claim that has not been assessed yet.
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteClaim(@PathVariable Long id) {
        claimService.deleteClaim(id);
        return ResponseEntity.noContent().build();
    }

    // Refuse a claim after its expertise.
    @PostMapping("/{id}/refuse")
    public ClaimResponse refuseClaim(@PathVariable Long id, @Valid @RequestBody RefusalRequest request) {
        return ClaimResponse.from(claimService.refuseClaim(id, request.motif()));
    }
}
