package ma.sinistrepro.claims.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import ma.sinistrepro.claims.domain.ClaimFile;
import ma.sinistrepro.claims.domain.ClaimStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/**
 * The saga transitions check the current status inside the UPDATE, never in memory: the database decides between
 * two concurrent messages. They return the number of rows changed; 0 means a replayed or late message.
 */
public interface ClaimFileRepository
        extends JpaRepository<ClaimFile, Long> {

    List<ClaimFile> findByPolicyIdOrderByDateSinistreDescIdDesc(Long policyId);

    Optional<ClaimFile> findByIdempotencyKey(String idempotencyKey);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update versioned ClaimFile c set c.statut = :target, c.souscripteurEmail = :email
            where c.id = :id and c.statut in :expected
            """)
    int advance(Long id, Collection<ClaimStatus> expected, ClaimStatus target, String email);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update versioned ClaimFile c set c.statut = ma.sinistrepro.claims.domain.ClaimStatus.ANNULE,
                   c.motifRefus = :motif
            where c.id = :id and c.statut in :expected
            """)
    int cancel(Long id, Collection<ClaimStatus> expected, String motif);
}
