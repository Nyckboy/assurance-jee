package ma.sinistrepro.indemnities.entity;

import jakarta.persistence.*;
import ma.sinistrepro.indemnities.enums.ProvisionStatus;

import java.math.BigDecimal;
import java.time.Instant;

// Montant réservé dans le fonds pour un sinistre. claim_id est unique : un événement rejoué ne réserve pas deux fois.
@Entity
@Table(
    name = "provisions",
    uniqueConstraints = @UniqueConstraint(name = "uk_provision_claim", columnNames = "claim_id")
)
public class Provision {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "claim_id", nullable = false)
    private Long claimId;

    @Column(nullable = false, precision = 15, scale = 2)
    private BigDecimal montant;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ProvisionStatus statut;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Provision() {
    }

    public Provision(Long claimId, BigDecimal montant, ProvisionStatus statut) {
        this.claimId = claimId;
        this.montant = montant;
        this.statut = statut;
        this.createdAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public Long getClaimId() {
        return claimId;
    }

    public BigDecimal getMontant() {
        return montant;
    }

    public ProvisionStatus getStatut() {
        return statut;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
