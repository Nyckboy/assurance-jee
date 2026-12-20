package ma.sinistrepro.indemnities.repository.messaging;

import ma.sinistrepro.indemnities.entity.messaging.ProcessedEvent;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessedEventRepository extends JpaRepository<ProcessedEvent, UUID> {
}
