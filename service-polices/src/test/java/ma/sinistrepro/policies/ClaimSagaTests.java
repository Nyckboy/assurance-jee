package ma.sinistrepro.policies;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import ma.sinistrepro.contratevent.commun.SinistrePayload;
import ma.sinistrepro.contratevent.sinistre.SinistreConfirmeEvent;
import ma.sinistrepro.contratevent.sinistre.SinistreCreeEvent;
import ma.sinistrepro.policies.api.GuaranteeRequest;
import ma.sinistrepro.policies.api.PolicyRequest;
import ma.sinistrepro.policies.domain.PolicyStatus;
import ma.sinistrepro.policies.repository.messaging.OutboxEventRepository;
import ma.sinistrepro.policies.repository.messaging.ProcessedEventRepository;
import ma.sinistrepro.policies.service.PolicyService;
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

/** Policy side of the saga: accepts or refuses a claim, and records the confirmed one. */
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=true",
        "spring.kafka.consumer.auto-offset-reset=earliest"
})
@EmbeddedKafka(
        // Small files: the default ones reserve about 1 GB per test class.
        brokerProperties = {"offsets.topic.num.partitions=1", "log.index.size.max.bytes=1048576"},
        partitions = 3, bootstrapServersProperty = "spring.kafka.bootstrap-servers", topics = {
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
    private PolicyService policyService;

    @Autowired
    private ProcessedEventRepository processedEvents;

    @Autowired
    private OutboxEventRepository outbox;

    @Test
    void coveredClaimIsValidatedWithTheDataOwnedByThePolicy() throws Exception {
        SinistreCreeEvent created = SinistreCreeEvent.racine("cmd-1",
                claim(101, policy(PolicyStatus.ACTIVE), "COLLISION", "4200.00"));
        send(SinistreCreeEvent.TOPIC, 101, created);

        JsonNode event = nextEvent("sinistre.police.validee", 101);
        assertThat(event.get("correlationId").asString()).isEqualTo("cmd-1");
        assertThat(event.get("causationId").asString()).isEqualTo(created.eventId().toString());
        assertThat(event.get("eventId").asString()).isNotEqualTo(created.eventId().toString());
        JsonNode claim = event.get("sinistre");
        assertThat(claim.get("souscripteurEmail").asString()).isEqualTo("insured@example.com");
        assertThat(claim.get("plafond").decimalValue()).isEqualByComparingTo("15000.00");
        assertThat(claim.get("franchise").decimalValue()).isEqualByComparingTo("500.00");
        assertThat(claim.get("montantProvision").isNull()).as("not decided yet").isTrue();
    }

    @Test
    void claimIsRefusedWithAReason() throws Exception {
        send(SinistreCreeEvent.TOPIC, 102, SinistreCreeEvent.racine("cmd-2",
                claim(102, policy(PolicyStatus.ACTIVE), "VOL", "4200.00")));
        send(SinistreCreeEvent.TOPIC, 103, SinistreCreeEvent.racine("cmd-3",
                claim(103, policy(PolicyStatus.SUSPENDED), "COLLISION", "4200.00")));
        send(SinistreCreeEvent.TOPIC, 104, SinistreCreeEvent.racine("cmd-4",
                claim(104, 999_999L, "COLLISION", "4200.00")));

        assertThat(nextEvent("sinistre.police.refusee", 102).get("motif").asString())
                .isEqualTo("No matching guarantee");
        assertThat(nextEvent("sinistre.police.refusee", 103).get("motif").asString())
                .isEqualTo("Policy is not active");
        assertThat(nextEvent("sinistre.police.refusee", 104).get("motif").asString()).contains("was not found");
    }

    @Test
    void confirmedClaimIsRecordedOnceEvenWhenReplayedAfterAnUnreadableMessage() throws Exception {
        Long policyId = policy(PolicyStatus.ACTIVE);
        SinistreCreeEvent created = SinistreCreeEvent.racine("cmd-5", claim(105, policyId, "COLLISION", "4200.00"));
        SinistreConfirmeEvent confirmed = SinistreConfirmeEvent.depuis(created, created.sinistre()
                .avecPolice("insured@example.com", BigDecimal.TEN, BigDecimal.ONE).avecStatut("DECLARE"));

        // Abandoned after 3 attempts: the next messages of the same partition are still processed.
        kafkaTemplate.send(SinistreConfirmeEvent.TOPIC, "105", "not json").get();
        send(SinistreConfirmeEvent.TOPIC, 105, confirmed);
        send(SinistreConfirmeEvent.TOPIC, 105, confirmed);

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() ->
                assertThat(policyService.findPolicyClaims(policyId)).hasSize(1));
        Thread.sleep(1500);
        assertThat(policyService.findPolicyClaims(policyId)).hasSize(1);
    }

    @Test
    void replayedClaimIsAnsweredOnce() throws Exception {
        SinistreCreeEvent created = SinistreCreeEvent.racine("cmd-6",
                claim(106, policy(PolicyStatus.ACTIVE), "COLLISION", "4200.00"));
        send(SinistreCreeEvent.TOPIC, 106, created);
        send(SinistreCreeEvent.TOPIC, 106, created);
        // Same key, so same partition: once this one is processed, the replay before it was too.
        SinistreCreeEvent last = SinistreCreeEvent.racine("cmd-7", claim(106, 999_999L, "COLLISION", "1.00"));
        send(SinistreCreeEvent.TOPIC, 106, last);

        await().atMost(Duration.ofSeconds(20)).until(() -> processedEvents.existsById(last.eventId()));
        assertThat(processedEvents.existsById(created.eventId())).isTrue();
        assertThat(outbox.findAll()).filteredOn(row -> row.getClePartition().equals("106")
                && row.getTopic().equals("sinistre.police.validee")).hasSize(1);
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(outbox.findAll())
                .filteredOn(row -> row.getClePartition().equals("106")).allMatch(row -> row.getStatut() == 1));
    }

    private Long policy(PolicyStatus status) {
        Long id = policyService.createPolicy(new PolicyRequest("insured@example.com", "AUTO",
                new BigDecimal("50000.00"), new BigDecimal("600.00"), LocalDate.of(2026, 1, 1), status)).id();
        policyService.addGuarantee(id, new GuaranteeRequest("COLLISION", new BigDecimal("15000.00"),
                new BigDecimal("500.00")));
        return id;
    }

    private static SinistrePayload claim(long id, Long policyId, String type, String amount) {
        return new SinistrePayload(id, policyId, null, Instant.now(), LocalDate.of(2026, 11, 1), type,
                new BigDecimal(amount), null, null, null, "EN_ATTENTE_POLICE");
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
