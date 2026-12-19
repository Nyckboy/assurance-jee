package ma.sinistrepro.indemnities.repository;

import ma.sinistrepro.indemnities.entity.ProvisionFund;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.math.BigDecimal;

public interface ProvisionFundRepository extends JpaRepository<ProvisionFund, Long> {

    // La vérification et le débit sont une seule requête : deux sinistres simultanés ne peuvent pas
    // dépenser le même argent. 0 ligne modifiée = fonds insuffisant.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ProvisionFund f set f.montantDisponible = f.montantDisponible - :montant
            where f.id = 1 and f.montantDisponible >= :montant
            """)
    int debiter(BigDecimal montant);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ProvisionFund f set f.montantDisponible = f.montantDisponible + :montant where f.id = 1")
    int crediter(BigDecimal montant);
}
