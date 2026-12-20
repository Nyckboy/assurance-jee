package ma.sinistrepro.indemnities.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;

// Fonds unique dans lequel les provisions sont prélevées (le « stock » de la saga).
@Entity
@Table(name = "provision_fund")
public class ProvisionFund {

    public static final Long ID = 1L;

    @Id
    private Long id;

    @Column(name = "montant_initial", nullable = false, precision = 15, scale = 2)
    private BigDecimal montantInitial;

    @Column(name = "montant_disponible", nullable = false, precision = 15, scale = 2)
    private BigDecimal montantDisponible;

    protected ProvisionFund() {
    }

    public ProvisionFund(BigDecimal montantInitial) {
        this.id = ID;
        this.montantInitial = montantInitial;
        this.montantDisponible = montantInitial;
    }

    public BigDecimal getMontantInitial() {
        return montantInitial;
    }

    public BigDecimal getMontantDisponible() {
        return montantDisponible;
    }
}
