package ma.sinistrepro.indemnities.entity.messaging;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.domain.Persistable;

/** Mark left by an event already handled, written in the same transaction as its effect. */
@Entity
@Table(name = "processed_event")
public class ProcessedEvent implements Persistable<UUID> {

    @Id
    private UUID eventId;

    @Column(nullable = false, updatable = false)
    private Instant traiteLe;

    protected ProcessedEvent() {
    }

    public ProcessedEvent(UUID eventId, Instant traiteLe) {
        this.eventId = eventId;
        this.traiteLe = traiteLe;
    }

    @Override
    public UUID getId() {
        return eventId;
    }

    /** Always inserted, never merged: a second mark for the same event must break the primary key. */
    @Override
    public boolean isNew() {
        return true;
    }

    public Instant getTraiteLe() {
        return traiteLe;
    }
}
