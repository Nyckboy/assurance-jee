package ma.sinistrepro.claims.repository.messaging;

import ma.sinistrepro.claims.domain.messaging.ProcessedEvent;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessedEventRepository extends JpaRepository<ProcessedEvent, UUID> {
}
