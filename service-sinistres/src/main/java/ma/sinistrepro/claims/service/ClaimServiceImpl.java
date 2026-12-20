package ma.sinistrepro.claims.service;

import java.util.List;
import java.util.UUID;

import feign.FeignException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ma.sinistrepro.claims.exception.ClaimNotCoveredException;
import ma.sinistrepro.claims.exception.IdempotencyKeyReusedException;
import ma.sinistrepro.claims.exception.InvalidClaimStatusException;
import ma.sinistrepro.claims.exception.InvalidRequestException;
import ma.sinistrepro.claims.exception.PolicyServiceUnavailableException;
import ma.sinistrepro.claims.exception.ResourceNotFoundException;

import ma.sinistrepro.claims.client.CoverageResponse;
import ma.sinistrepro.claims.client.PolicyClient;
import ma.sinistrepro.claims.domain.ClaimFile;
import ma.sinistrepro.claims.domain.ClaimStatus;
import ma.sinistrepro.claims.event.ClaimDeclaredEvent;
import ma.sinistrepro.claims.event.OutboxPublisher;
import ma.sinistrepro.contratevent.sinistre.SinistreAnnuleEvent;
import ma.sinistrepro.claims.repository.ClaimFileRepository;

@Service
public class ClaimServiceImpl implements ClaimService {

    private final ClaimFileRepository claimFileRepository;
    private final PolicyClient policyClient;
    private final OutboxPublisher outboxPublisher;
    private final ClaimPayloadMapper payloadMapper;

    public ClaimServiceImpl(
            ClaimFileRepository claimFileRepository,
            PolicyClient policyClient,
            OutboxPublisher outboxPublisher,
            ClaimPayloadMapper payloadMapper) {
        this.claimFileRepository = claimFileRepository;
        this.policyClient = policyClient;
        this.outboxPublisher = outboxPublisher;
        this.payloadMapper = payloadMapper;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ClaimFile> getAllClaims() {
        return claimFileRepository.findAll();
    }

    @Override
    @Transactional(readOnly = true)
    public List<ClaimFile> getClaimsByPolicyId(Long policyId) {
        return claimFileRepository.findByPolicyIdOrderByDateSinistreDescIdDesc(policyId);
    }

    @Override
    @Transactional(readOnly = true)
    public ClaimFile getClaimById(Long id) {
        if (id == null || id <= 0) {
            throw new InvalidRequestException("Invalid claim ID");
        }
        return claimFileRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Claim not found: " + id));
    }

    @Override
    @Transactional
    public ClaimFile createClaim(ClaimFile claim) {
        return createClaim(claim, null).claim();
    }

    @Override
    @Transactional
    public ClaimCreation createClaim(ClaimFile claim, String idempotencyKey) {
        validate(claim);

        String key = Idempotency.normalizeKey(idempotencyKey);
        String fingerprint = key == null ? null : Idempotency.fingerprint(claim.getPolicyId(),
                claim.getSouscripteurEmail(), claim.getDateSinistre(), claim.getType(), claim.getMontantDeclare());
        if (key != null) {
            ClaimFile existing = claimFileRepository.findByIdempotencyKey(key).orElse(null);
            if (existing != null) {
                if (!fingerprint.equals(existing.getRequestFingerprint())) {
                    throw new IdempotencyKeyReusedException();
                }
                // Same request sent again: nothing is saved and no event is published.
                return new ClaimCreation(existing, false);
            }
        }

        verifyCoverage(claim);

        // Ignore identifiers and mutable status submitted by the caller.
        ClaimFile newClaim = new ClaimFile();
        newClaim.setPolicyId(claim.getPolicyId());
        newClaim.setSouscripteurEmail(claim.getSouscripteurEmail());
        newClaim.setDateSinistre(claim.getDateSinistre());
        newClaim.setType(claim.getType());
        newClaim.setMontantDeclare(claim.getMontantDeclare());
        newClaim.setIdempotencyKey(key);
        newClaim.setRequestFingerprint(fingerprint);

        ClaimFile saved = claimFileRepository.save(newClaim);

        // Written to the outbox in this transaction, sent to Kafka after the commit.
        UUID eventId = UUID.randomUUID();
        outboxPublisher.publish(ClaimDeclaredEvent.TOPIC, saved.getId(), eventId, new ClaimDeclaredEvent(
                eventId, saved.getId(), saved.getPolicyId(), saved.getSouscripteurEmail(),
                saved.getDateSinistre(), saved.getType(), saved.getMontantDeclare()));

        return new ClaimCreation(saved, true);
    }

    @Override
    @Transactional
    public ClaimFile updateClaim(Long id, ClaimFile changes) {
        ClaimFile claim = getClaimById(id);
        requireStatus(claim, ClaimStatus.DECLARE, "modified");
        validate(changes);
        if (!claim.getPolicyId().equals(changes.getPolicyId())) {
            throw new InvalidRequestException("The policy of a claim cannot change");
        }
        verifyCoverage(changes);

        claim.setSouscripteurEmail(changes.getSouscripteurEmail());
        claim.setDateSinistre(changes.getDateSinistre());
        claim.setType(changes.getType());
        claim.setMontantDeclare(changes.getMontantDeclare());
        return claim;
    }

    @Override
    @Transactional
    public void deleteClaim(Long id) {
        ClaimFile claim = getClaimById(id);
        requireStatus(claim, ClaimStatus.DECLARE, "deleted");
        announceCancellation(claim, ClaimStatus.ANNULE, "Claim deleted");
        claimFileRepository.delete(claim);
    }

    @Override
    @Transactional
    public ClaimFile refuseClaim(Long id, String motif) {
        ClaimFile claim = getClaimById(id);
        requireStatus(claim, ClaimStatus.EN_EXPERTISE, "refused");
        claim.setStatut(ClaimStatus.REFUSE);
        claim.setMotifRefus(motif);
        announceCancellation(claim, ClaimStatus.REFUSE, motif);
        return claim;
    }

    // Compensation: service-indemnites releases the provision and cancels the unpaid indemnity of this claim.
    private void announceCancellation(ClaimFile claim, ClaimStatus status, String motif) {
        outboxPublisher.publish(SinistreAnnuleEvent.TOPIC, SinistreAnnuleEvent.racine(
                payloadMapper.correlationId(claim), payloadMapper.toPayload(claim).avecStatut(status.name()), motif));
    }

    private static void requireStatus(ClaimFile claim, ClaimStatus required, String action) {
        if (claim.getStatut() != required) {
            throw new InvalidClaimStatusException("Claim " + claim.getId() + " is " + claim.getStatut()
                    + ": only a claim in status " + required + " can be " + action);
        }
    }

    private static void validate(ClaimFile claim) {
        if (claim == null
                || claim.getPolicyId() == null
                || claim.getPolicyId() <= 0
                || claim.getSouscripteurEmail() == null
                || claim.getSouscripteurEmail().isBlank()
                || claim.getDateSinistre() == null
                || claim.getType() == null
                || claim.getType().isBlank()
                || claim.getMontantDeclare() == null
                || claim.getMontantDeclare().signum() <= 0) {
            throw new InvalidRequestException("Invalid claim data");
        }
    }

    // Asks service-polices whether the policy is active and covers this type of claim.
    private void verifyCoverage(ClaimFile claim) {
        final CoverageResponse coverage;
        try {
            coverage = policyClient.verifyCoverage(claim.getPolicyId(), claim.getType());
        } catch (FeignException.NotFound exception) {
            throw new InvalidRequestException("Insurance policy not found", exception);
        } catch (FeignException exception) {
            throw new PolicyServiceUnavailableException("Policy verification unavailable", exception);
        }

        if (coverage == null || !coverage.covered()) {
            throw new ClaimNotCoveredException("Insurance does not cover this claim"
                    + (coverage == null ? "" : ": " + coverage.reason()));
        }
    }
}
