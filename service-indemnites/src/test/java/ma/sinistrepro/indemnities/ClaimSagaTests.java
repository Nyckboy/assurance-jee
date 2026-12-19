package ma.sinistrepro.indemnities;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import ma.sinistrepro.contratevent.commun.SinistrePayload;
import ma.sinistrepro.contratevent.police.SinistrePoliceValideeEvent;
import ma.sinistrepro.contratevent.sinistre.SinistreCreeEvent;
import ma.sinistrepro.indemnities.enums.ProvisionStatus;
import ma.sinistrepro.indemnities.repository.ProvisionRepository;
import ma.sinistrepro.indemnities.service.ProvisionService;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Indemnity side of the saga: the provision fund. */
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=true",
        "spring.kafka.consumer.auto-offset-reset=earliest",
        "indemnites.provision-fund.initial-amount=100000.00"
})
@EmbeddedKafka(partitions = 3, bootstrapServersProperty = "spring.kafka.bootstrap-servers", topics = {
        "sinistre.cree", "sinistre.police.validee", "sinistre.police.refusee", "sinistre.provision.reservee",
        "sinistre.provision.refusee", "sinistre.confirme", "sinistre.annule",
        "claim-declared", "expertise-completed", "indemnity-paid"})
class ClaimSagaTests {

    @Autowired
    private EmbeddedKafkaBroker broker;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private ProvisionService provisionService;

    @Autowired
    private ProvisionRepository provisions;

    @Test
    void provisionIsReservedOnceEvenWhenTheMessageIsReplayed() throws Exception {
        BigDecimal before = available();
        SinistrePoliceValideeEvent validated = validated(201, "4200.00");
        send(SinistrePoliceValideeEvent.TOPIC, 201, validated);
        send(SinistrePoliceValideeEvent.TOPIC, 201, validated);

        JsonNode event = nextEvent("sinistre.provision.reservee", 201);
        assertThat(event.get("causationId").asString()).isEqualTo(validated.eventId().toString());
        assertThat(event.get("provisionId").isNumber()).isTrue();
        assertThat(event.get("sinistre").get("montantProvision").decimalValue()).isEqualByComparingTo("3700.00");

        Thread.sleep(1500);
        assertThat(available()).isEqualByComparingTo(before.subtract(new BigDecimal("3700.00")));
        assertThat(provisions.findByClaimId(201L).orElseThrow().getStatut()).isEqualTo(ProvisionStatus.ACQUISE);
    }

    @Test
    void insufficientFundRefusesAndWritesNothing() throws Exception {
        BigDecimal before = available();
        send(SinistrePoliceValideeEvent.TOPIC, 202, validated(202, "900000.00"));

        assertThat(nextEvent("sinistre.provision.refusee", 202).get("motif").asString()).contains("insuffisant");
        assertThat(available()).isEqualByComparingTo(before);
        assertThat(provisions.existsByClaimId(202L)).isFalse();
    }

    private BigDecimal available() {
        return provisionService.getFund().montantDisponible();
    }

    private static SinistrePoliceValideeEvent validated(long claimId, String amount) {
        SinistreCreeEvent created = SinistreCreeEvent.racine("cmd-" + claimId, new SinistrePayload(claimId, 3L, null,
                Instant.now(), LocalDate.of(2026, 11, 1), "COLLISION", new BigDecimal(amount), null, null, null,
                "EN_ATTENTE_POLICE"));
        return SinistrePoliceValideeEvent.depuis(created, created.sinistre()
                .avecPolice("insured@example.com", new BigDecimal("1000000.00"), new BigDecimal("500.00")));
    }

    private void send(String topic, long claimId, Object event) throws Exception {
        kafkaTemplate.send(topic, String.valueOf(claimId), jsonMapper.writeValueAsString(event)).get();
    }

    private JsonNode nextEvent(String topic, long claimId) {
        Map<String, Object> properties = KafkaTestUtils.consumerProps(broker, "test-" + UUID.randomUUID(), false);
        properties.put("auto.offset.reset", "earliest");
        try (KafkaConsumer<String, String> consumer =
                     new KafkaConsumer<>(properties, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(topic));
            long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
            while (System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> message : consumer.poll(Duration.ofMillis(300))) {
                    if (message.key().equals(String.valueOf(claimId))) {
                        return jsonMapper.readTree(message.value());
                    }
                }
            }
        }
        throw new AssertionError("No " + topic + " event for claim " + claimId);
    }
}
