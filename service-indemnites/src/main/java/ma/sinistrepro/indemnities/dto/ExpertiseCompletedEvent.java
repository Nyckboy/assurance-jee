package ma.sinistrepro.indemnities.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.UUID;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ExpertiseCompletedEvent(
        UUID eventId,
        Long claimId
) {
}
