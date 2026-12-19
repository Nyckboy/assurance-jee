package ma.sinistrepro.indemnities.repository;

import ma.sinistrepro.indemnities.entity.Indemnity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface IndemnityRepository extends JpaRepository<Indemnity, Long> {

    Optional<Indemnity> findByClaimId(Long claimId);

    List<Indemnity> findByClaimIdIn(Collection<Long> claimIds);

    boolean existsByClaimId(Long claimId);
}
