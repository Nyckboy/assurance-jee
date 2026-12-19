package ma.sinistrepro.indemnities.service;

import jakarta.annotation.PostConstruct;
import ma.sinistrepro.contratevent.commun.SinistrePayload;
import ma.sinistrepro.contratevent.indemnite.SinistreProvisionRefuseeEvent;
import ma.sinistrepro.contratevent.indemnite.SinistreProvisionReserveeEvent;
import ma.sinistrepro.contratevent.police.SinistrePoliceValideeEvent;
import ma.sinistrepro.indemnities.dto.ProvisionFundResponse;
import ma.sinistrepro.indemnities.dto.ProvisionResponse;
import ma.sinistrepro.indemnities.entity.Provision;
import ma.sinistrepro.indemnities.entity.ProvisionFund;
import ma.sinistrepro.indemnities.enums.ProvisionStatus;
import ma.sinistrepro.indemnities.exception.ResourceNotFoundException;
import ma.sinistrepro.indemnities.messaging.SagaMessage;
import ma.sinistrepro.indemnities.repository.ProvisionFundRepository;
import ma.sinistrepro.indemnities.repository.ProvisionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

/**
 * Côté indemnités de la saga : réserve une provision par sinistre dans un fonds.
 * Vérification, débit et insertion de la provision sont dans une seule transaction.
 */
@Service
@Transactional
public class ProvisionService {

    private static final Logger log = LoggerFactory.getLogger(ProvisionService.class);

    private final ProvisionRepository provisionRepository;
    private final ProvisionFundRepository fundRepository;
    private final IndemnityCalculator indemnityCalculator;
    private final ApplicationEventPublisher eventPublisher;
    private final BigDecimal montantInitial;

    public ProvisionService(
            ProvisionRepository provisionRepository,
            ProvisionFundRepository fundRepository,
            IndemnityCalculator indemnityCalculator,
            ApplicationEventPublisher eventPublisher,
            @Value("${indemnites.provision-fund.initial-amount:100000.00}") BigDecimal montantInitial) {
        this.provisionRepository = provisionRepository;
        this.fundRepository = fundRepository;
        this.indemnityCalculator = indemnityCalculator;
        this.eventPublisher = eventPublisher;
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
            eventPublisher.publishEvent(new SagaMessage(SinistreProvisionRefuseeEvent.TOPIC,
                    SinistreProvisionRefuseeEvent.depuis(event, sinistre, motif)));
            return;
        }

        // Si deux copies du message arrivent en même temps, la contrainte d'unicité annule la seconde,
        // débit compris.
        Provision provision = provisionRepository.saveAndFlush(
                new Provision(sinistre.id(), montant, ProvisionStatus.ACQUISE));
        log.info("Sinistre {} : provision de {} réservée", sinistre.id(), montant.toPlainString());
        eventPublisher.publishEvent(new SagaMessage(SinistreProvisionReserveeEvent.TOPIC,
                SinistreProvisionReserveeEvent.depuis(event, sinistre.avecProvision(montant), provision.getId())));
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
