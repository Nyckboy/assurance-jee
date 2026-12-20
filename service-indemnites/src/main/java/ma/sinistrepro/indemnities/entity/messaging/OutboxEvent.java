package ma.sinistrepro.indemnities.entity.messaging;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * An event to send to Kafka, written in the same transaction as the change it announces: both exist, or neither.
 * It describes the transport, not the business: it stays out of the business model.
 */
@Entity
@Table(name = "outbox_event")
public class OutboxEvent {

    /** Not acknowledged by the broker yet. */
    public static final int PENDING = 0;
    /** Acknowledged by the broker. */
    public static final int SENT = 1;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, updatable = false)
    private UUID eventId;

    @Column(nullable = false, updatable = false)
    private String clePartition;

    @Column(nullable = false, updatable = false)
    private String topic;

    /** The exact text sent to Kafka, serialized once. */
    @Lob
    @Column(nullable = false, updatable = false)
    private String payload;

    @Column(nullable = false)
    private int statut = PENDING;

    @Column(nullable = false, updatable = false)
    private Instant creeLe;

    private Instant envoyeLe;

    protected OutboxEvent() {
    }

    public OutboxEvent(UUID eventId, String clePartition, String topic, String payload, Instant creeLe) {
        this.eventId = eventId;
        this.clePartition = clePartition;
        this.topic = topic;
        this.payload = payload;
        this.creeLe = creeLe;
    }

    public Long getId() {
        return id;
    }

    public UUID getEventId() {
        return eventId;
    }

    public String getClePartition() {
        return clePartition;
    }

    public String getTopic() {
        return topic;
    }

    public String getPayload() {
        return payload;
    }

    public int getStatut() {
        return statut;
    }

    public Instant getCreeLe() {
        return creeLe;
    }

    public Instant getEnvoyeLe() {
        return envoyeLe;
    }
}
