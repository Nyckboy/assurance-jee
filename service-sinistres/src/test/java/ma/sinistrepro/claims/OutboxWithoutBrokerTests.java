package ma.sinistrepro.claims;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import ma.sinistrepro.claims.domain.messaging.OutboxEvent;
import ma.sinistrepro.claims.repository.messaging.OutboxEventRepository;
import ma.sinistrepro.claims.service.ClaimSagaService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** Kafka down: the claim is accepted at once and its event waits in the outbox. */
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "spring.kafka.bootstrap-servers=localhost:1",
        "spring.kafka.producer.properties.max.block.ms=2000"
})
class OutboxWithoutBrokerTests {

    @Autowired
    private ClaimSagaService sagaService;

    @Autowired
    private OutboxEventRepository outbox;

    @Test
    void claimIsAcceptedWithoutWaitingAndItsEventStaysPending() throws Exception {
        Instant before = Instant.now();
        sagaService.start(3L, LocalDate.of(2026, 11, 1), "COLLISION", new BigDecimal("4200.00"), null);
        assertThat(Duration.between(before, Instant.now())).isLessThan(Duration.ofMillis(1500));

        Thread.sleep(3000);
        assertThat(outbox.findAll()).singleElement().satisfies(row -> {
            assertThat(row.getStatut()).isEqualTo(OutboxEvent.PENDING);
            assertThat(row.getEnvoyeLe()).isNull();
        });
    }
}
