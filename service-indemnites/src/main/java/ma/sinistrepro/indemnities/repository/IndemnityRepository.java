package ma.sinistrepro.indemnities.repository;

import ma.sinistrepro.indemnities.entity.Indemnity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface IndemnityRepository extends JpaRepository<Indemnity, Long> {

    Optional<Indemnity> findByClaimId(Long claimId);

    List<Indemnity> findByClaimIdIn(Collection<Long> claimIds);

    // Compensation de la saga : une indemnité déjà payée n'est jamais annulée.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update versioned Indemnity i set i.statut = ma.sinistrepro.indemnities.enums.IndemnityStatus.ANNULEE
            where i.claimId = :claimId and i.statut in (
                ma.sinistrepro.indemnities.enums.IndemnityStatus.EN_ATTENTE,
                ma.sinistrepro.indemnities.enums.IndemnityStatus.CALCULEE)
            """)
    int annulerNonPayee(Long claimId);

    boolean existsByClaimId(Long claimId);
}
