package ma.sinistrepro.claims.service;

import static ma.sinistrepro.claims.domain.ClaimStatus.DECLARE;
import static ma.sinistrepro.claims.domain.ClaimStatus.EN_ATTENTE_POLICE;
import static ma.sinistrepro.claims.domain.ClaimStatus.EN_ATTENTE_PROVISION;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import ma.sinistrepro.claims.domain.ClaimFile;
import ma.sinistrepro.claims.domain.ClaimStatus;
import ma.sinistrepro.claims.event.OutboxPublisher;
import ma.sinistrepro.claims.event.ProcessedEventJournal;
import ma.sinistrepro.claims.exception.IdempotencyKeyReusedException;
import ma.sinistrepro.claims.exception.InvalidClaimStatusException;
import ma.sinistrepro.claims.exception.ResourceNotFoundException;
import ma.sinistrepro.claims.repository.ClaimFileRepository;
import ma.sinistrepro.contratevent.commun.EnvelopeEvenement;
import ma.sinistrepro.contratevent.indemnite.SinistreProvisionRefuseeEvent;
import ma.sinistrepro.contratevent.indemnite.SinistreProvisionReserveeEvent;
import ma.sinistrepro.contratevent.police.SinistrePoliceRefuseeEvent;
import ma.sinistrepro.contratevent.police.SinistrePoliceValideeEvent;
import ma.sinistrepro.contratevent.sinistre.SinistreAnnuleEvent;
import ma.sinistrepro.contratevent.sinistre.SinistreConfirmeEvent;
import ma.sinistrepro.contratevent.sinistre.SinistreCreeEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Claim side of the choreographed saga. The claim is saved at once and calls nobody; each fact published by
 * service-polices or service-indemnites then moves it one step further.
 *
 * <p>Kafka keeps the order within a topic only, so a provision may be announced before the policy check.
 * A reserved (or refused) provision proves that the policy was accepted: both waiting statuses are valid then.
 *
 * <p>Two guards: processed_event stops the same event received twice, and the conditional transition stops a late
 * event, or the same fact published again under a new eventId.
 */
@Service
@Transactional
public class ClaimSagaService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ClaimSagaService.class);

    private static final List<ClaimStatus> WAITING = List.of(EN_ATTENTE_POLICE, EN_ATTENTE_PROVISION);
    private static final List<ClaimStatus> CANCELLABLE = List.of(EN_ATTENTE_PROVISION, DECLARE);

    private final ClaimFileRepository claimFileRepository;
    private final ClaimPayloadMapper payloadMapper;
    private final OutboxPublisher outboxPublisher;
    private final ProcessedEventJournal processedEvents;

    public ClaimSagaService(ClaimFileRepository claimFileRepository, ClaimPayloadMapper payloadMapper,
                            OutboxPublisher outboxPublisher, ProcessedEventJournal processedEvents) {
        this.claimFileRepository = claimFileRepository;
        this.payloadMapper = payloadMapper;
        this.outboxPublisher = outboxPublisher;
        this.processedEvents = processedEvents;
    }

    /** Records the claim and starts the saga. Nothing is verified here: recorded does not mean confirmed. */
    public ClaimCreation start(Long policyId, LocalDate dateSinistre, String type, BigDecimal montantDeclare,
                               String idempotencyKey) {
        String requestedKey = Idempotency.normalizeKey(idempotencyKey);
        String fingerprint = Idempotency.fingerprint("saga", policyId, dateSinistre, type, montantDeclare);
        if (requestedKey != null) {
            ClaimFile existing = claimFileRepository.findByIdempotencyKey(requestedKey).orElse(null);
            if (existing != null) {
                if (!fingerprint.equals(existing.getRequestFingerprint())) {
                    throw new IdempotencyKeyReusedException();
                }
                return new ClaimCreation(existing, false);
            }
        }

        ClaimFile claim = new ClaimFile();
        claim.setPolicyId(policyId);
        claim.setDateSinistre(dateSinistre);
        claim.setType(type);
        claim.setMontantDeclare(montantDeclare);
        claim.setStatut(EN_ATTENTE_POLICE);
        // The key is also the correlationId of the whole process, so a claim always has one.
        claim.setIdempotencyKey(requestedKey != null ? requestedKey : UUID.randomUUID().toString());
        claim.setRequestFingerprint(fingerprint);
        ClaimFile saved = claimFileRepository.save(claim);

        outboxPublisher.publish(SinistreCreeEvent.TOPIC, SinistreCreeEvent.racine(payloadMapper.correlationId(saved),
                payloadMapper.toPayload(saved)));
        return new ClaimCreation(saved, true);
    }

    public void onPolicyValidated(SinistrePoliceValideeEvent event) {
        if (!processedEvents.markProcessed(event.eventId())) {
            return;
        }
        int changed = claimFileRepository.advance(event.sinistre().id(), List.of(EN_ATTENTE_POLICE),
                EN_ATTENTE_PROVISION, event.sinistre().souscripteurEmail());
        report(changed, SinistrePoliceValideeEvent.TOPIC, event, EN_ATTENTE_PROVISION);
    }

    public void onPolicyRefused(SinistrePoliceRefuseeEvent event) {
        if (!processedEvents.markProcessed(event.eventId())) {
            return;
        }
        cancel(SinistrePoliceRefuseeEvent.TOPIC, event, List.of(EN_ATTENTE_POLICE), event.motif());
    }

    public void onProvisionReserved(SinistreProvisionReserveeEvent event) {
        if (!processedEvents.markProcessed(event.eventId())) {
            return;
        }
        int changed = claimFileRepository.advance(event.sinistre().id(), WAITING, DECLARE,
                event.sinistre().souscripteurEmail());
        if (report(changed, SinistreProvisionReserveeEvent.TOPIC, event, DECLARE)) {
            outboxPublisher.publish(SinistreConfirmeEvent.TOPIC,
                    SinistreConfirmeEvent.depuis(event, event.sinistre().avecStatut(DECLARE.name())));
        }
    }

    public void onProvisionRefused(SinistreProvisionRefuseeEvent event) {
        if (!processedEvents.markProcessed(event.eventId())) {
            return;
        }
        cancel(SinistreProvisionRefuseeEvent.TOPIC, event, WAITING, event.motif());
    }

    /**
     * Cancels a confirmed claim at the caller's request. This service only announces the fact:
     * service-indemnites owns the provision and gives it back when it receives sinistre.annule.
     */
    public ClaimFile cancelClaim(Long id, String motif) {
        ClaimFile claim = claimFileRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Claim not found: " + id));
        ClaimStatus current = claim.getStatut();
        SinistreAnnuleEvent event = SinistreAnnuleEvent.racine(payloadMapper.correlationId(claim),
                payloadMapper.toPayload(claim).avecStatut(ClaimStatus.ANNULE.name()), motif);
        if (claimFileRepository.cancel(id, CANCELLABLE, motif) == 0) {
            throw new InvalidClaimStatusException("Claim " + id + " is " + current
                    + ": only a claim in status EN_ATTENTE_PROVISION or DECLARE can be cancelled");
        }
        outboxPublisher.publish(SinistreAnnuleEvent.TOPIC, event);
        return claimFileRepository.findById(id).orElseThrow();
    }

    /** sinistre.annule received: applies it without publishing anything, otherwise it would feed itself. */
    public void onCancelled(SinistreAnnuleEvent event) {
        if (!processedEvents.markProcessed(event.eventId())) {
            return;
        }
        int changed = claimFileRepository.cancel(event.sinistre().id(), CANCELLABLE, event.motif());
        report(changed, SinistreAnnuleEvent.TOPIC, event, ClaimStatus.ANNULE);
    }

    private void cancel(String topic, EnvelopeEvenement event, List<ClaimStatus> expected, String motif) {
        int changed = claimFileRepository.cancel(event.sinistre().id(), expected, motif);
        if (report(changed, topic, event, ClaimStatus.ANNULE)) {
            outboxPublisher.publish(SinistreAnnuleEvent.TOPIC, SinistreAnnuleEvent.depuis(event,
                    event.sinistre().avecStatut(ClaimStatus.ANNULE.name()), motif));
        }
    }

    // No row changed is information, not a failure: the message is too late, or repeats a known fact.
    private static boolean report(int changed, String topic, EnvelopeEvenement event, ClaimStatus target) {
        if (changed == 0) {
            LOGGER.info("{} ignored for claim {}: already handled or too late (eventId={})", topic,
                    event.sinistre().id(), event.eventId());
            return false;
        }
        LOGGER.info("{}: claim {} is now {}", topic, event.sinistre().id(), target);
        return true;
    }
}
