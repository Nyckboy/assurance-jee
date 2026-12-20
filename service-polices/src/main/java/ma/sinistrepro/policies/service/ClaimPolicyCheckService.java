package ma.sinistrepro.policies.service;

import ma.sinistrepro.contratevent.commun.SinistrePayload;
import ma.sinistrepro.contratevent.police.SinistrePoliceRefuseeEvent;
import ma.sinistrepro.contratevent.police.SinistrePoliceValideeEvent;
import ma.sinistrepro.contratevent.sinistre.SinistreConfirmeEvent;
import ma.sinistrepro.contratevent.sinistre.SinistreCreeEvent;
import ma.sinistrepro.policies.api.CoverageVerificationResponse;
import ma.sinistrepro.policies.event.ClaimDeclaredEvent;
import ma.sinistrepro.policies.event.OutboxPublisher;
import ma.sinistrepro.policies.event.ProcessedEventJournal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Policy side of the claim saga: decides whether the policy covers a claim, and publishes the result.
 * The rule is the one of the synchronous coverage check: the policy exists, is ACTIVE, and has a matching guarantee.
 */
@Service
@Transactional
public class ClaimPolicyCheckService {

    private static final Logger log = LoggerFactory.getLogger(ClaimPolicyCheckService.class);

    private final PolicyService policyService;
    private final OutboxPublisher outboxPublisher;
    private final ProcessedEventJournal processedEvents;

    public ClaimPolicyCheckService(PolicyService policyService, OutboxPublisher outboxPublisher,
                                   ProcessedEventJournal processedEvents) {
        this.policyService = policyService;
        this.outboxPublisher = outboxPublisher;
        this.processedEvents = processedEvents;
    }

    /** One transaction: inbox guard, decision, outbox row. */
    public void onClaimCreated(SinistreCreeEvent event) {
        if (!processedEvents.markProcessed(event.eventId())) {
            return;
        }
        SinistrePayload claim = event.sinistre();
        // Looked up without an exception: a thrown one would roll back this transaction and publish nothing.
        if (!policyService.policyExists(claim.policyId())) {
            refuse(event, "Policy " + claim.policyId() + " was not found");
            return;
        }
        CoverageVerificationResponse coverage = policyService.verifyCoverage(claim.policyId(), claim.type());
        if (!coverage.covered()) {
            refuse(event, coverage.reason());
            return;
        }

        String email = policyService.findPolicy(claim.policyId()).souscripteurEmail();
        log.info("Claim {}: policy {} covers {}", claim.id(), claim.policyId(), claim.type());
        outboxPublisher.publish(SinistrePoliceValideeEvent.TOPIC,
                SinistrePoliceValideeEvent.depuis(event,
                        claim.avecPolice(email, coverage.plafond(), coverage.franchise())));
    }

    /** The claim is confirmed: records it on the policy and emails the policyholder, once per claim (recordDeclaredClaim holds the guard). */
    public void onClaimConfirmed(SinistreConfirmeEvent event) {
        SinistrePayload claim = event.sinistre();
        policyService.recordDeclaredClaim(new ClaimDeclaredEvent(event.eventId(), claim.id(), claim.policyId(),
                claim.souscripteurEmail(), claim.dateSinistre(), claim.type(), claim.montantDeclare()));
    }

    private void refuse(SinistreCreeEvent event, String reason) {
        log.info("Claim {} refused by policy {}: {}", event.sinistre().id(), event.sinistre().policyId(), reason);
        outboxPublisher.publish(SinistrePoliceRefuseeEvent.TOPIC,
                SinistrePoliceRefuseeEvent.depuis(event, event.sinistre(), reason));
    }
}
