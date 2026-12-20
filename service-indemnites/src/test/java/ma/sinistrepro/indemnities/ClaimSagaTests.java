package ma.sinistrepro.indemnities;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import ma.sinistrepro.contratevent.commun.SinistrePayload;
import ma.sinistrepro.contratevent.police.SinistrePoliceValideeEvent;
import ma.sinistrepro.contratevent.sinistre.SinistreCreeEvent;
import ma.sinistrepro.contratevent.sinistre.SinistreAnnuleEvent;
import ma.sinistrepro.indemnities.entity.Indemnity;
import ma.sinistrepro.indemnities.enums.IndemnityStatus;
import ma.sinistrepro.indemnities.enums.ProvisionStatus;
import ma.sinistrepro.indemnities.repository.IndemnityRepository;
import ma.sinistrepro.indemnities.repository.ProvisionRepository;
import ma.sinistrepro.indemnities.repository.messaging.OutboxEventRepository;
import ma.sinistrepro.indemnities.repository.messaging.ProcessedEventRepository;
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
    private ProvisionService provisionService;

    @Autowired
    private ProcessedEventRepository processedEvents;

    @Autowired
    private OutboxEventRepository outbox;

    @Autowired
    private ProvisionRepository provisions;

    @Autowired
    private IndemnityRepository indemnities;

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
    void sameFactUnderANewEventIdReservesNothingMore() throws Exception {
        BigDecimal before = available();
        SinistrePoliceValideeEvent validated = validated(206, "4200.00");
        SinistrePoliceValideeEvent republished = validated(206, "4200.00");
        send(SinistrePoliceValideeEvent.TOPIC, 206, validated);
        send(SinistrePoliceValideeEvent.TOPIC, 206, republished);

        await().atMost(Duration.ofSeconds(20)).until(() -> processedEvents.existsById(republished.eventId()));
        assertThat(available()).isEqualByComparingTo(before.subtract(new BigDecimal("3700.00")));
        assertThat(outbox.findAll()).filteredOn(row -> row.getClePartition().equals("206")).hasSize(1);
    }

    @Test
    void insufficientFundRefusesAndWritesNothing() throws Exception {
        BigDecimal before = available();
        send(SinistrePoliceValideeEvent.TOPIC, 202, validated(202, "900000.00"));

        assertThat(nextEvent("sinistre.provision.refusee", 202).get("motif").asString()).contains("insuffisant");
        assertThat(available()).isEqualByComparingTo(before);
        assertThat(provisions.existsByClaimId(202L)).isFalse();
    }

    @Test
    void cancelledClaimGivesItsProvisionBackOnceAndCancelsItsIndemnity() throws Exception {
        BigDecimal before = available();
        SinistrePoliceValideeEvent validated = validated(203, "4200.00");
        send(SinistrePoliceValideeEvent.TOPIC, 203, validated);
        awaitProvision(203, ProvisionStatus.ACQUISE);
        saveIndemnity(203, IndemnityStatus.CALCULEE);

        SinistreAnnuleEvent cancelled = SinistreAnnuleEvent.depuis(validated, validated.sinistre(), "Doublon");
        send(SinistreAnnuleEvent.TOPIC, 203, cancelled);
        send(SinistreAnnuleEvent.TOPIC, 203, cancelled);

        awaitProvision(203, ProvisionStatus.LIBEREE);
        Thread.sleep(1500);
        assertThat(available()).as("credited once").isEqualByComparingTo(before);
        assertThat(indemnities.findByClaimId(203L).orElseThrow().getStatut()).isEqualTo(IndemnityStatus.ANNULEE);
    }

    @Test
    void cancellationReceivedBeforeTheReservationBlocksNoMoney() throws Exception {
        BigDecimal before = available();
        SinistrePoliceValideeEvent validated = validated(204, "4200.00");
        send(SinistreAnnuleEvent.TOPIC, 204,
                SinistreAnnuleEvent.depuis(validated, validated.sinistre(), "Doublon"));
        awaitProvision(204, ProvisionStatus.LIBEREE);

        send(SinistrePoliceValideeEvent.TOPIC, 204, validated);
        Thread.sleep(2000);
        assertThat(available()).isEqualByComparingTo(before);
        assertThat(provisions.findByClaimId(204L).orElseThrow().getStatut()).isEqualTo(ProvisionStatus.LIBEREE);
    }

    @Test
    void paidClaimConsumesItsProvisionAndCannotBeReleased() throws Exception {
        BigDecimal before = available();
        SinistrePoliceValideeEvent validated = validated(205, "4200.00");
        send(SinistrePoliceValideeEvent.TOPIC, 205, validated);
        awaitProvision(205, ProvisionStatus.ACQUISE);
        saveIndemnity(205, IndemnityStatus.PAYEE);

        // 3700.00 were set aside, 3500.00 are paid: 200.00 go back to the fund.
        provisionService.consommer(205L, new BigDecimal("3500.00"));
        send(SinistreAnnuleEvent.TOPIC, 205,
                SinistreAnnuleEvent.depuis(validated, validated.sinistre(), "Trop tard"));
        Thread.sleep(2000);

        assertThat(available()).isEqualByComparingTo(before.subtract(new BigDecimal("3500.00")));
        assertThat(provisions.findByClaimId(205L).orElseThrow().getStatut()).isEqualTo(ProvisionStatus.CONSOMMEE);
        assertThat(indemnities.findByClaimId(205L).orElseThrow().getStatut()).isEqualTo(IndemnityStatus.PAYEE);
    }

    private void awaitProvision(long claimId, ProvisionStatus expected) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(provisions.findByClaimId(claimId))
                .hasValueSatisfying(provision -> assertThat(provision.getStatut()).isEqualTo(expected)));
    }

    private void saveIndemnity(long claimId, IndemnityStatus status) {
        Indemnity indemnity = new Indemnity();
        indemnity.setClaimId(claimId);
        indemnity.setMontantCalcule(new BigDecimal("3500.00"));
        indemnity.setFranchiseAppliquee(new BigDecimal("500.00"));
        indemnity.setStatut(status);
        indemnities.save(indemnity);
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
