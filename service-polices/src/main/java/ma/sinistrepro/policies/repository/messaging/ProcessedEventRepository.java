package ma.sinistrepro.policies.repository.messaging;

import ma.sinistrepro.policies.domain.messaging.ProcessedEvent;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessedEventRepository extends JpaRepository<ProcessedEvent, UUID> {
}
