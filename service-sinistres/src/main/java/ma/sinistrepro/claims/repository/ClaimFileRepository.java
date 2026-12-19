package ma.sinistrepro.claims.repository;

import java.util.List;
import java.util.Optional;
import ma.sinistrepro.claims.domain.ClaimFile;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClaimFileRepository
        extends JpaRepository<ClaimFile, Long> {

    List<ClaimFile> findByPolicyIdOrderByDateSinistreDescIdDesc(Long policyId);

    Optional<ClaimFile> findByIdempotencyKey(String idempotencyKey);
}
