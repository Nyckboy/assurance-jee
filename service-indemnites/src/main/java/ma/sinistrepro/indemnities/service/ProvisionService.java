package ma.sinistrepro.indemnities.service;

import jakarta.annotation.PostConstruct;
import ma.sinistrepro.contratevent.commun.SinistrePayload;
import ma.sinistrepro.contratevent.indemnite.SinistreProvisionRefuseeEvent;
import ma.sinistrepro.contratevent.indemnite.SinistreProvisionReserveeEvent;
import ma.sinistrepro.contratevent.police.SinistrePoliceValideeEvent;
import ma.sinistrepro.contratevent.sinistre.SinistreAnnuleEvent;
import ma.sinistrepro.indemnities.dto.ProvisionFundResponse;
import ma.sinistrepro.indemnities.dto.ProvisionResponse;
import ma.sinistrepro.indemnities.entity.Provision;
import ma.sinistrepro.indemnities.entity.ProvisionFund;
import ma.sinistrepro.indemnities.enums.ProvisionStatus;
import ma.sinistrepro.indemnities.exception.ResourceNotFoundException;
import ma.sinistrepro.indemnities.messaging.OutboxPublisher;
import ma.sinistrepro.indemnities.messaging.ProcessedEventJournal;
import ma.sinistrepro.indemnities.repository.IndemnityRepository;
import ma.sinistrepro.indemnities.repository.ProvisionFundRepository;
import ma.sinistrepro.indemnities.repository.ProvisionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

/**
 * Côté indemnités de la saga : réserve une provision par sinistre dans un fonds.
 * Garde (processed_event), débit, provision et écriture dans l'outbox sont dans une seule transaction.
 * Seul propriétaire du fonds, il est aussi le seul à pouvoir rendre une provision.
 */
@Service
@Transactional
public class ProvisionService {

    private static final Logger log = LoggerFactory.getLogger(ProvisionService.class);

    private final ProvisionRepository provisionRepository;
    private final ProvisionFundRepository fundRepository;
    private final IndemnityRepository indemnityRepository;
    private final IndemnityCalculator indemnityCalculator;
    private final OutboxPublisher outboxPublisher;
    private final ProcessedEventJournal processedEvents;
    private final BigDecimal montantInitial;

    public ProvisionService(
            ProvisionRepository provisionRepository,
            ProvisionFundRepository fundRepository,
            IndemnityRepository indemnityRepository,
            IndemnityCalculator indemnityCalculator,
            OutboxPublisher outboxPublisher,
            ProcessedEventJournal processedEvents,
            @Value("${indemnites.provision-fund.initial-amount:100000.00}") BigDecimal montantInitial) {
        this.provisionRepository = provisionRepository;
        this.fundRepository = fundRepository;
        this.indemnityRepository = indemnityRepository;
        this.indemnityCalculator = indemnityCalculator;
        this.outboxPublisher = outboxPublisher;
        this.processedEvents = processedEvents;
        this.montantInitial = montantInitial;
    }

    // Avant le démarrage des consommateurs Kafka, pour que le premier message trouve déjà le fonds.
    @PostConstruct
    void initialiserFonds() {
        if (!fundRepository.existsById(ProvisionFund.ID)) {
            fundRepository.save(new ProvisionFund(montantInitial));
        }
    }

    public void reserver(SinistrePoliceValideeEvent event) {
        if (!processedEvents.markProcessed(event.eventId())) {
            return;
        }
        SinistrePayload sinistre = event.sinistre();

        if (provisionRepository.existsByClaimId(sinistre.id())) {
            log.info("Sinistre {} : provision déjà traitée, message ignoré (eventId={})",
                    sinistre.id(), event.eventId());
            return;
        }

        // Le montant maximal que l'assureur pourrait devoir pour ce sinistre, d'après la déclaration.
        BigDecimal montant = indemnityCalculator.calculate(
                sinistre.montantDeclare(), sinistre.plafond(), sinistre.franchise());

        if (fundRepository.debiter(montant) == 0) {
            String motif = "Fonds de provision insuffisant pour réserver " + montant.toPlainString();
            log.info("Sinistre {} : {}", sinistre.id(), motif);
            outboxPublisher.publish(SinistreProvisionRefuseeEvent.TOPIC,
                    SinistreProvisionRefuseeEvent.depuis(event, sinistre, motif));
            return;
        }

        // Si deux copies du message arrivent en même temps, la contrainte d'unicité annule la seconde,
        // débit compris.
        Provision provision = provisionRepository.saveAndFlush(
                new Provision(sinistre.id(), montant, ProvisionStatus.ACQUISE));
        log.info("Sinistre {} : provision de {} réservée", sinistre.id(), montant.toPlainString());
        outboxPublisher.publish(SinistreProvisionReserveeEvent.TOPIC,
                SinistreProvisionReserveeEvent.depuis(event, sinistre.avecProvision(montant), provision.getId()));
    }

    /**
     * Compensation : le sinistre est annulé ou refusé. Rend le montant au fonds et annule l'indemnité non payée.
     * Idempotent : seule une provision ACQUISE est recréditée.
     */
    public void liberer(SinistreAnnuleEvent event) {
        if (!processedEvents.markProcessed(event.eventId())) {
            return;
        }
        Long claimId = event.sinistre().id();
        Provision provision = provisionRepository.findByClaimId(claimId).orElse(null);

        if (provision == null) {
            // Kafka ne garantit pas l'ordre entre deux topics : sinistre.police.validee peut arriver après.
            // Cette provision vide, déjà libérée, l'empêchera de réserver de l'argent pour un sinistre annulé.
            provisionRepository.saveAndFlush(new Provision(claimId, BigDecimal.ZERO, ProvisionStatus.LIBEREE));
        } else if (provisionRepository.terminer(claimId, ProvisionStatus.LIBEREE) == 1) {
            fundRepository.crediter(provision.getMontant());
            log.info("Sinistre {} : provision de {} libérée ({})", claimId,
                    provision.getMontant().toPlainString(), event.motif());
        } else {
            log.info("Sinistre {} : provision déjà {}, rien à libérer", claimId, provision.getStatut());
        }

        if (indemnityRepository.annulerNonPayee(claimId) == 1) {
            log.info("Sinistre {} : indemnité annulée", claimId);
        }
    }

    /** L'indemnité est payée : la provision est consommée, et l'écart avec le montant payé est régularisé. */
    public void consommer(Long claimId, BigDecimal montantPaye) {
        provisionRepository.findByClaimId(claimId).ifPresent(provision -> {
            if (provisionRepository.terminer(claimId, ProvisionStatus.CONSOMMEE) == 1) {
                fundRepository.crediter(provision.getMontant().subtract(montantPaye));
            }
        });
    }

    @Transactional(readOnly = true)
    public List<ProvisionResponse> getProvisions() {
        return provisionRepository.findAll().stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public ProvisionResponse getProvisionByClaimId(Long claimId) {
        return provisionRepository.findByClaimId(claimId)
                .map(this::toResponse)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Aucune provision pour le sinistre : " + claimId));
    }

    @Transactional(readOnly = true)
    public ProvisionFundResponse getFund() {
        ProvisionFund fund = fundRepository.findById(ProvisionFund.ID).orElseThrow();
        return new ProvisionFundResponse(fund.getMontantInitial(), fund.getMontantDisponible());
    }

    private ProvisionResponse toResponse(Provision provision) {
        return new ProvisionResponse(provision.getId(), provision.getClaimId(), provision.getMontant(),
                provision.getStatut(), provision.getCreatedAt());
    }
}
