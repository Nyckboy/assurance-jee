
package ma.sinistrepro.claims.domain;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "claim_files")
public class ClaimFile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long policyId;

    // Null while the saga is waiting for service-polices, which owns the policyholder's email.
    @Column
    private String souscripteurEmail;

    @Column(nullable = false, updatable = false)
    private Instant dateDeclaration = Instant.now();

    @Column(nullable = false)
    private LocalDate dateSinistre;

    @Column(nullable = false)
    private String type;

    @Column(nullable = false, precision = 15, scale = 2)
    private BigDecimal montantDeclare;

    @Column(precision = 15, scale = 2)
    private BigDecimal montantRetenu;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ClaimStatus statut = ClaimStatus.DECLARE;

    // Set when the claim is refused or cancelled.
    @Column(length = 500)
    private String motifRefus;

    // Idempotent creation: the caller's Idempotency-Key and a fingerprint of the request it came with.
    @Column(unique = true, length = 100)
    private String idempotencyKey;

    @Column(length = 64)
    private String requestFingerprint;

    // Detects a concurrent change, for example an expertise recorded while the claim is being cancelled.
    @Version
    private Long version;

    public ClaimFile() {
    }

    public Long getId() {
        return id;
    }

    public Long getPolicyId() {
        return policyId;
    }

    public void setPolicyId(Long policyId) {
        this.policyId = policyId;
    }

    public String getSouscripteurEmail() {
        return souscripteurEmail;
    }

    public void setSouscripteurEmail(String souscripteurEmail) {
        this.souscripteurEmail = souscripteurEmail;
    }

    public Instant getDateDeclaration() {
        return dateDeclaration;
    }

    public LocalDate getDateSinistre() {
        return dateSinistre;
    }

    public void setDateSinistre(LocalDate dateSinistre) {
        this.dateSinistre = dateSinistre;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public BigDecimal getMontantDeclare() {
        return montantDeclare;
    }

    public void setMontantDeclare(BigDecimal montantDeclare) {
        this.montantDeclare = montantDeclare;
    }

    public BigDecimal getMontantRetenu() {
        return montantRetenu;
    }

    public void setMontantRetenu(BigDecimal montantRetenu) {
        this.montantRetenu = montantRetenu;
    }

    public ClaimStatus getStatut() {
        return statut;
    }

    public void setStatut(ClaimStatus statut) {
        this.statut = statut;
    }

    public String getMotifRefus() {
        return motifRefus;
    }

    public void setMotifRefus(String motifRefus) {
        this.motifRefus = motifRefus;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public String getRequestFingerprint() {
        return requestFingerprint;
    }

    public void setRequestFingerprint(String requestFingerprint) {
        this.requestFingerprint = requestFingerprint;
    }
}
