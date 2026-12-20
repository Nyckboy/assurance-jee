package ma.sinistrepro.indemnities.repository.messaging;

import ma.sinistrepro.indemnities.entity.messaging.OutboxEvent;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, Long> {

    Optional<OutboxEvent> findByEventId(UUID eventId);

    /** The oldest rows with this status, created before the given time. */
    List<OutboxEvent> findTop100ByStatutAndCreeLeBeforeOrderById(int statut, Instant limit);

    /** Opens its own transaction: the broker's acknowledgement arrives on a Kafka thread, outside any other one. */
    @Transactional
    @Modifying
    @Query("update OutboxEvent e set e.statut = 1, e.envoyeLe = :sentAt where e.id = :id and e.statut = 0")
    int markSent(Long id, Instant sentAt);
}
