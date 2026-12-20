package ma.sinistrepro.claims.api;

import jakarta.validation.Valid;
import java.net.URI;
import ma.sinistrepro.claims.service.ClaimCreation;
import ma.sinistrepro.claims.service.ClaimSagaService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

// Asynchronous creation and cancellation of a claim (choreographed saga). POST /api/claims remains the synchronous one.
@RestController
@RequestMapping("/api/claims")
public class ClaimSagaController {

    private final ClaimSagaService sagaService;

    public ClaimSagaController(ClaimSagaService sagaService) {
        this.sagaService = sagaService;
    }

    // 202: the claim is recorded, not confirmed. GET on the Location tells where it stands.
    @PostMapping("/new")
    public ResponseEntity<ClaimResponse> startClaim(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody SagaClaimRequest request) {
        ClaimCreation creation;
        try {
            creation = start(request, idempotencyKey);
        } catch (DataIntegrityViolationException exception) {
            // Two requests with the same new key at the same time: trying again finds the first one's claim.
            creation = start(request, idempotencyKey);
        }
        return ResponseEntity
                .status(creation.created() ? HttpStatus.ACCEPTED : HttpStatus.OK)
                .location(URI.create("/api/claims/" + creation.claim().getId()))
                .body(ClaimResponse.from(creation.claim()));
    }

    // Cancels a claim that has not been assessed yet. Its provision is released through Kafka.
    @PostMapping("/{id}/cancel")
    public ClaimResponse cancelClaim(@PathVariable Long id, @Valid @RequestBody RefusalRequest request) {
        return ClaimResponse.from(sagaService.cancelClaim(id, request.motif()));
    }

    private ClaimCreation start(SagaClaimRequest request, String idempotencyKey) {
        return sagaService.start(request.policyId(), request.dateSinistre(), request.type(),
                request.montantDeclare(), idempotencyKey);
    }
}
