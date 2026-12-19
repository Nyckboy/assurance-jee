package ma.sinistrepro.indemnities.repository;

import ma.sinistrepro.indemnities.entity.Provision;
import ma.sinistrepro.indemnities.enums.ProvisionStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface ProvisionRepository extends JpaRepository<Provision, Long> {

    Optional<Provision> findByClaimId(Long claimId);

    boolean existsByClaimId(Long claimId);

    // Seule une provision ACQUISE change de statut. 0 ligne modifiée = déjà libérée, consommée, ou inexistante.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update Provision p set p.statut = :statut
            where p.claimId = :claimId and p.statut = ma.sinistrepro.indemnities.enums.ProvisionStatus.ACQUISE
            """)
    int terminer(Long claimId, ProvisionStatus statut);
}
