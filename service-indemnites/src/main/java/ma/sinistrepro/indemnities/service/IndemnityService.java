package ma.sinistrepro.indemnities.service;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import ma.sinistrepro.indemnities.client.ClaimResponse;
import ma.sinistrepro.indemnities.client.ClaimServiceClient;
import ma.sinistrepro.indemnities.client.CoverageResponse;
import ma.sinistrepro.indemnities.client.PolicyServiceClient;
import ma.sinistrepro.indemnities.dto.ExpertiseCompletedEvent;
import ma.sinistrepro.indemnities.dto.IndemnityPaidEvent;
import ma.sinistrepro.indemnities.dto.IndemnityRequest;
import ma.sinistrepro.indemnities.dto.IndemnityResponse;
import ma.sinistrepro.indemnities.entity.Indemnity;
import ma.sinistrepro.indemnities.enums.IndemnityStatus;
import ma.sinistrepro.indemnities.exception.ResourceConflictException;
import ma.sinistrepro.indemnities.exception.ResourceNotFoundException;
import ma.sinistrepro.indemnities.messaging.OutboxPublisher;
import ma.sinistrepro.indemnities.messaging.ProcessedEventJournal;
import ma.sinistrepro.indemnities.repository.IndemnityRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class IndemnityService {

    private static final Logger log = LoggerFactory.getLogger(IndemnityService.class);

    // Statuts du sinistre, définis par service-sinistres.
    private static final String STATUT_DECLARE = "DECLARE";
    private static final String STATUT_EN_EXPERTISE = "EN_EXPERTISE";
    private static final String STATUT_REFUSE = "REFUSE";
    private static final String STATUT_ANNULE = "ANNULE";

    private final IndemnityRepository indemnityRepository;
    private final ClaimServiceClient claimServiceClient;
    private final PolicyServiceClient policyServiceClient;
    private final IndemnityCalculator indemnityCalculator;
    private final OutboxPublisher outboxPublisher;
    private final ProvisionService provisionService;
    private final ProcessedEventJournal processedEvents;

    // Constructeur conservé pour les tests unitaires existants.
    public IndemnityService(
            IndemnityRepository indemnityRepository,
            ClaimServiceClient claimServiceClient,
            PolicyServiceClient policyServiceClient,
            IndemnityCalculator indemnityCalculator) {
        this(
                indemnityRepository,
                claimServiceClient,
                policyServiceClient,
                indemnityCalculator,
                null,
                null,
                null
        );
    }

    @Autowired
    public IndemnityService(
            IndemnityRepository indemnityRepository,
            ClaimServiceClient claimServiceClient,
            PolicyServiceClient policyServiceClient,
            IndemnityCalculator indemnityCalculator,
            OutboxPublisher outboxPublisher,
            ProvisionService provisionService,
            ProcessedEventJournal processedEvents) {

        this.indemnityRepository = indemnityRepository;
        this.claimServiceClient = claimServiceClient;
        this.policyServiceClient = policyServiceClient;
        this.indemnityCalculator = indemnityCalculator;
        this.outboxPublisher = outboxPublisher;
        this.provisionService = provisionService;
        this.processedEvents = processedEvents;
    }

    /** Une seule transaction : garde (processed_event) puis calcul. Si le calcul échoue, la marque est annulée avec lui. */
    public void handleExpertiseCompleted(ExpertiseCompletedEvent event) {
        if (!processedEvents.markProcessed(event.eventId())) {
            return;
        }
        handleExpertiseCompleted(event.claimId());
    }

    public void handleExpertiseCompleted(Long claimId) {
        if (claimId == null || claimId <= 0) {
            throw new IllegalArgumentException(
                    "L'identifiant du sinistre doit être positif."
            );
        }

        if (indemnityRepository.existsByClaimId(claimId)) {
            return;
        }

        try {
            calculateIndemnity(claimId);
        } catch (ResourceConflictException exception) {
            // Le sinistre a été refusé entre-temps : réessayer le message n'y changerait rien.
            log.warn("Calcul ignoré pour le sinistre {} : {}", claimId, exception.getMessage());
        }
    }

    public IndemnityResponse calculateIndemnity(Long claimId) {

        if (claimId == null || claimId <= 0) {
            throw new IllegalArgumentException(
                    "L'identifiant du sinistre doit être positif."
            );
        }

        if (indemnityRepository.existsByClaimId(claimId)) {
            throw new ResourceConflictException(
                    "Une indemnité existe déjà pour ce sinistre : " + claimId
            );
        }

        ClaimResponse claim = claimServiceClient.getClaimById(claimId);

        if (claim == null) {
            throw new ResourceNotFoundException(
                    "Le sinistre demandé est introuvable : " + claimId
            );
        }

        if (STATUT_REFUSE.equals(claim.statut()) || STATUT_ANNULE.equals(claim.statut())) {
            throw new ResourceConflictException(
                    "Le sinistre " + claimId + " est " + claim.statut() + " : aucune indemnité ne peut être calculée."
            );
        }

        if (claim.policyId() == null
                || claim.type() == null
                || claim.type().isBlank()
                || claim.montantRetenu() == null) {
            throw new IllegalArgumentException(
                    "Le sinistre ne contient pas toutes les informations nécessaires au calcul."
            );
        }

        CoverageResponse coverage = policyServiceClient.verifyCoverage(
                claim.policyId(),
                claim.type()
        );

        if (coverage == null) {
            throw new IllegalArgumentException(
                    "Le service des polices n'a retourné aucune information de couverture."
            );
        }

        if (!coverage.covered()) {
            throw new IllegalArgumentException(
                    "Le sinistre n'est pas couvert par la police : "
                            + coverage.reason()
            );
        }

        if (coverage.plafond() == null || coverage.franchise() == null) {
            throw new IllegalArgumentException(
                    "Le plafond ou la franchise de la garantie est manquant."
            );
        }

        var montantCalcule = indemnityCalculator.calculate(
                claim.montantRetenu(),
                coverage.plafond(),
                coverage.franchise()
        );

        Indemnity indemnity = new Indemnity();
        indemnity.setClaimId(claimId);
        indemnity.setMontantCalcule(montantCalcule);
        indemnity.setFranchiseAppliquee(coverage.franchise());
        indemnity.setStatut(IndemnityStatus.CALCULEE);

        return toResponse(indemnityRepository.save(indemnity));
    }

    public IndemnityResponse createIndemnity(IndemnityRequest request) {

        if (indemnityRepository.existsByClaimId(request.getClaimId())) {
            throw new ResourceConflictException(
                    "Une indemnité existe déjà pour ce sinistre : " + request.getClaimId()
            );
        }

        verifyClaimAcceptsIndemnity(request.getClaimId());

        Indemnity indemnity = new Indemnity();
        indemnity.setClaimId(request.getClaimId());
        indemnity.setMontantCalcule(request.getMontantCalcule());
        indemnity.setFranchiseAppliquee(request.getFranchiseAppliquee());
        indemnity.setStatut(IndemnityStatus.EN_ATTENTE);

        return toResponse(indemnityRepository.save(indemnity));
    }

    public IndemnityResponse confirmPayment(Long id) {

        if (outboxPublisher == null) {
            throw new IllegalStateException(
                    "Le mécanisme Outbox n'est pas configuré."
            );
        }

        Indemnity indemnity = findIndemnityById(id);

        // Évite de publier plusieurs événements pour le même paiement.
        if (indemnity.getStatut() == IndemnityStatus.PAYEE) {
            return toResponse(indemnity);
        }

        if (indemnity.getStatut() != IndemnityStatus.CALCULEE) {
            throw new ResourceConflictException(
                    "Seule une indemnité calculée peut être confirmée comme payée."
            );
        }

        // Récupération du policyId officiel auprès du service des sinistres.
        ClaimResponse claim =
                claimServiceClient.getClaimById(indemnity.getClaimId());

        if (claim == null || claim.policyId() == null) {
            throw new IllegalArgumentException(
                    "Impossible de récupérer la police associée au sinistre."
            );
        }

        // Un sinistre refusé après le calcul de l'indemnité ne doit jamais être payé.
        if (!STATUT_EN_EXPERTISE.equals(claim.statut())) {
            throw new ResourceConflictException(
                    "Le sinistre " + indemnity.getClaimId() + " est " + claim.statut()
                            + " : seul un sinistre " + STATUT_EN_EXPERTISE + " peut être indemnisé."
            );
        }

        LocalDate dateVirement = LocalDate.now();

        indemnity.setDateVirement(dateVirement);
        indemnity.setStatut(IndemnityStatus.PAYEE);

        Indemnity saved = indemnityRepository.save(indemnity);

        // Écrit dans l'outbox dans cette transaction, envoyé à Kafka après le commit.
        UUID eventId = UUID.randomUUID();
        outboxPublisher.publish(IndemnityPaidEvent.TOPIC, saved.getClaimId(), eventId, new IndemnityPaidEvent(
                eventId,
                saved.getId(),
                saved.getClaimId(),
                claim.policyId(),
                saved.getMontantCalcule(),
                saved.getDateVirement()
        ));

        provisionService.consommer(saved.getClaimId(), saved.getMontantCalcule());

        return toResponse(saved);
    }

    @Transactional(readOnly = true)
    public List<IndemnityResponse> getAllIndemnities() {
        return indemnityRepository.findAll()
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<IndemnityResponse> getIndemnitiesByClaimIds(List<Long> claimIds) {
        return indemnityRepository.findByClaimIdIn(claimIds)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public IndemnityResponse getIndemnityById(Long id) {
        return toResponse(findIndemnityById(id));
    }

    public IndemnityResponse updateIndemnity(Long id, IndemnityRequest request) {

        Indemnity indemnity = findIndemnityById(id);

        if (indemnity.getStatut() == IndemnityStatus.PAYEE) {
            throw new ResourceConflictException(
                    "Une indemnité déjà payée ne peut pas être modifiée."
            );
        }

        if (!indemnity.getClaimId().equals(request.getClaimId())) {
            if (indemnityRepository.existsByClaimId(request.getClaimId())) {
                throw new ResourceConflictException(
                        "Une indemnité existe déjà pour ce sinistre : " + request.getClaimId()
                );
            }
            verifyClaimAcceptsIndemnity(request.getClaimId());
        }

        indemnity.setClaimId(request.getClaimId());
        indemnity.setMontantCalcule(request.getMontantCalcule());
        indemnity.setFranchiseAppliquee(request.getFranchiseAppliquee());

        return toResponse(indemnityRepository.save(indemnity));
    }

    public void deleteIndemnity(Long id) {
        Indemnity indemnity = findIndemnityById(id);

        if (indemnity.getStatut() == IndemnityStatus.PAYEE) {
            throw new ResourceConflictException(
                    "Une indemnité déjà payée ne peut pas être supprimée."
            );
        }

        indemnityRepository.delete(indemnity);
    }

    // Validation de la référence distante : le sinistre doit exister (404 sinon) et être ouvert (DECLARE ou EN_EXPERTISE).
    private void verifyClaimAcceptsIndemnity(Long claimId) {
        ClaimResponse claim = claimServiceClient.getClaimById(claimId);

        if (claim == null) {
            throw new ResourceNotFoundException(
                    "Le sinistre demandé est introuvable : " + claimId
            );
        }

        if (!STATUT_DECLARE.equals(claim.statut()) && !STATUT_EN_EXPERTISE.equals(claim.statut())) {
            throw new ResourceConflictException(
                    "Le sinistre " + claimId + " est " + claim.statut()
                            + " : il n'accepte pas d'indemnité."
            );
        }
    }

    private Indemnity findIndemnityById(Long id) {
        return indemnityRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Indemnité introuvable avec l'identifiant : " + id
                ));
    }

    private IndemnityResponse toResponse(Indemnity indemnity) {
        return new IndemnityResponse(
                indemnity.getId(),
                indemnity.getClaimId(),
                indemnity.getMontantCalcule(),
                indemnity.getFranchiseAppliquee(),
                indemnity.getDateVirement(),
                indemnity.getStatut()
        );
    }
}