package ma.sinistrepro.claims;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import ma.sinistrepro.claims.client.PolicyClient;
import ma.sinistrepro.claims.domain.ClaimFile;
import ma.sinistrepro.claims.domain.ClaimStatus;
import ma.sinistrepro.claims.repository.ClaimFileRepository;
import ma.sinistrepro.claims.repository.messaging.OutboxEventRepository;
import ma.sinistrepro.claims.repository.messaging.ProcessedEventRepository;
import ma.sinistrepro.claims.service.ClaimSagaService;
import org.springframework.transaction.support.TransactionTemplate;
import ma.sinistrepro.contratevent.commun.SinistrePayload;
import ma.sinistrepro.contratevent.indemnite.SinistreProvisionRefuseeEvent;
import ma.sinistrepro.contratevent.indemnite.SinistreProvisionReserveeEvent;
import ma.sinistrepro.contratevent.police.SinistrePoliceRefuseeEvent;
import ma.sinistrepro.contratevent.police.SinistrePoliceValideeEvent;
import ma.sinistrepro.contratevent.sinistre.SinistreAnnuleEvent;
import ma.sinistrepro.contratevent.sinistre.SinistreCreeEvent;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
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

/** Claim side of the saga: 202, then one conditional transition per fact received from Kafka. */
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

    private static final String CLAIM = """
            {"policyId":3,"dateSinistre":"2026-11-01","type":"COLLISION","montantDeclare":4200.00}
            """;

    @Autowired
    private EmbeddedKafkaBroker broker;

    @Autowired
    private KafkaTemplate<String, String> kafkaTemplate;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private ClaimFileRepository claims;

    @Autowired
    private ProcessedEventRepository processedEvents;

    @Autowired
    private OutboxEventRepository outbox;

    @Autowired
    private ClaimSagaService sagaService;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private WebApplicationContext context;

    @MockitoBean
    private PolicyClient policyClient;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
    }

    @Test
    void claimIsAcceptedWithoutCallingAnyoneAndPublished() throws Exception {
        String key = UUID.randomUUID().toString();
        start(key).andExpect(status().isAccepted()).andExpect(jsonPath("$.statut").value("EN_ATTENTE_POLICE"));
        start(key).andExpect(status().isOk());

        ClaimFile claim = claims.findByIdempotencyKey(key).orElseThrow();
        JsonNode event = nextEvent("sinistre.cree", claim.getId());
        assertThat(event.get("eventId").asString()).isNotBlank();
        assertThat(event.get("eventVersion").asInt()).isEqualTo(1);
        assertThat(event.get("occurredAt").asString()).endsWith("Z");
        assertThat(event.get("correlationId").asString()).isEqualTo(key);
        assertThat(event.get("causationId").isNull()).isTrue();
        assertThat(event.get("sinistre").get("souscripteurEmail").isNull()).isTrue();
        assertThat(event.get("sinistre").get("dateSinistre").asString()).isEqualTo("2026-11-01");
        assertThat(event.get("sinistre").get("statut").asString()).isEqualTo("EN_ATTENTE_POLICE");
        verifyNoInteractions(policyClient);
    }

    @Test
    void acceptedPolicyThenReservedProvisionConfirmTheClaim() throws Exception {
        SinistreCreeEvent created = startedClaim();
        Long id = created.sinistre().id();
        SinistrePoliceValideeEvent validated = validated(created);

        send(SinistrePoliceValideeEvent.TOPIC, id, validated);
        awaitStatus(id, ClaimStatus.EN_ATTENTE_PROVISION);
        SinistreProvisionReserveeEvent reserved = reserved(validated);
        send(SinistreProvisionReserveeEvent.TOPIC, id, reserved);
        awaitStatus(id, ClaimStatus.DECLARE);

        JsonNode confirmed = nextEvent("sinistre.confirme", id);
        assertThat(confirmed.get("causationId").asString()).isEqualTo(reserved.eventId().toString());
        assertThat(confirmed.get("correlationId").asString()).isEqualTo(created.correlationId());
        assertThat(confirmed.get("sinistre").get("statut").asString()).isEqualTo("DECLARE");
        assertThat(claims.findById(id).orElseThrow().getSouscripteurEmail()).isEqualTo("insured@example.com");
    }

    @Test
    void provisionAnnouncedBeforeThePolicyCheckStillConfirmsTheClaim() throws Exception {
        SinistreCreeEvent created = startedClaim();
        Long id = created.sinistre().id();
        SinistrePoliceValideeEvent validated = validated(created);

        send(SinistreProvisionReserveeEvent.TOPIC, id, reserved(validated));
        awaitStatus(id, ClaimStatus.DECLARE);
        // The late message and a replay change nothing.
        send(SinistrePoliceValideeEvent.TOPIC, id, validated);
        send(SinistrePoliceRefuseeEvent.TOPIC, id,
                SinistrePoliceRefuseeEvent.depuis(created, created.sinistre(), "late"));
        Thread.sleep(2000);
        assertThat(claims.findById(id).orElseThrow().getStatut()).isEqualTo(ClaimStatus.DECLARE);
    }

    @Test
    void refusedPolicyCancelsTheClaimWithItsReason() throws Exception {
        SinistreCreeEvent created = startedClaim();
        Long id = created.sinistre().id();

        send(SinistrePoliceRefuseeEvent.TOPIC, id,
                SinistrePoliceRefuseeEvent.depuis(created, created.sinistre(), "No matching guarantee"));

        awaitStatus(id, ClaimStatus.ANNULE);
        assertThat(claims.findById(id).orElseThrow().getMotifRefus()).isEqualTo("No matching guarantee");
        assertThat(nextEvent("sinistre.annule", id).get("motif").asString()).isEqualTo("No matching guarantee");
    }

    @Test
    void refusedProvisionCancelsTheClaim() throws Exception {
        SinistreCreeEvent created = startedClaim();
        Long id = created.sinistre().id();
        SinistrePoliceValideeEvent validated = validated(created);

        send(SinistreProvisionRefuseeEvent.TOPIC, id,
                SinistreProvisionRefuseeEvent.depuis(validated, validated.sinistre(), "Fonds insuffisant"));

        awaitStatus(id, ClaimStatus.ANNULE);
        assertThat(nextEvent("sinistre.annule", id).get("sinistre").get("statut").asString()).isEqualTo("ANNULE");
    }

    @Test
    void confirmedClaimCanBeCancelledByTheCallerOnce() throws Exception {
        Long id = confirmedClaim();

        cancel(id).andExpect(status().isOk()).andExpect(jsonPath("$.statut").value("ANNULE"));

        JsonNode event = nextEvent("sinistre.annule", id);
        assertThat(event.get("causationId").isNull()).as("a request, not a message, caused it").isTrue();
        cancel(id).andExpect(status().isConflict());
    }

    @Test
    void cancellationReadFromKafkaIsAppliedWithoutBeingPublishedAgain() throws Exception {
        Long id = confirmedClaim();
        SinistrePayload payload = new SinistrePayload(id, 3L, null, null, null, "COLLISION", BigDecimal.TEN,
                null, null, null, "ANNULE");

        send(SinistreAnnuleEvent.TOPIC, id, SinistreAnnuleEvent.racine("manual", payload, "Doublon"));

        awaitStatus(id, ClaimStatus.ANNULE);
        Thread.sleep(1500);
        assertThat(countEvents("sinistre.annule", id)).isEqualTo(1);
    }

    @Test
    void refusalAfterTheExpertiseIsAnnounced() throws Exception {
        Long id = confirmedClaim();
        mockMvc.perform(post("/api/claims/" + id + "/expertises").contentType(MediaType.APPLICATION_JSON).content("""
                {"expertNom":"Expert A","date":"2026-11-05","montantEstime":4000.00,"avis":"Choc avant"}
                """)).andExpect(status().isCreated());
        cancel(id).andExpect(status().isConflict());

        mockMvc.perform(post("/api/claims/" + id + "/refuse").contentType(MediaType.APPLICATION_JSON)
                .content("{\"motif\":\"Dommage exclu\"}")).andExpect(status().isOk());

        assertThat(nextEvent("sinistre.annule", id).get("sinistre").get("statut").asString()).isEqualTo("REFUSE");
        Thread.sleep(1500);
        assertThat(claims.findById(id).orElseThrow().getStatut()).isEqualTo(ClaimStatus.REFUSE);
    }

    @Test
    void sameEventIsStoppedByTheInboxAndSameFactByTheTransition() throws Exception {
        SinistreCreeEvent created = startedClaim();
        Long id = created.sinistre().id();
        SinistrePoliceValideeEvent validated = validated(created);
        SinistreProvisionReserveeEvent reserved = reserved(validated);
        // Same content, new eventId: the inbox lets it through.
        SinistreProvisionReserveeEvent republished = reserved(validated);

        send(SinistreProvisionReserveeEvent.TOPIC, id, reserved);
        send(SinistreProvisionReserveeEvent.TOPIC, id, reserved);
        send(SinistreProvisionReserveeEvent.TOPIC, id, republished);

        await().atMost(Duration.ofSeconds(20)).until(() -> processedEvents.existsById(republished.eventId()));
        assertThat(processedEvents.existsById(reserved.eventId())).isTrue();
        assertThat(outbox.findAll()).filteredOn(row -> row.getTopic().equals("sinistre.confirme")
                && row.getClePartition().equals(id.toString())).as("confirmed once").hasSize(1);
    }

    @Test
    void failedHandlingLeavesNoMarkSoTheEventCanBeRetried() {
        SinistreCreeEvent created = SinistreCreeEvent.racine("rollback", new SinistrePayload(999_999L, 3L, null, null,
                null, "COLLISION", BigDecimal.TEN, null, null, null, "EN_ATTENTE_POLICE"));
        SinistrePoliceValideeEvent validated = validated(created);

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
            sagaService.onPolicyValidated(validated);
            assertThat(processedEvents.existsById(validated.eventId())).isTrue();
            throw new IllegalStateException("on purpose");
        })).hasMessage("on purpose");

        assertThat(processedEvents.existsById(validated.eventId())).isFalse();
    }

    private Long confirmedClaim() throws Exception {
        SinistreCreeEvent created = startedClaim();
        Long id = created.sinistre().id();
        send(SinistreProvisionReserveeEvent.TOPIC, id, reserved(validated(created)));
        awaitStatus(id, ClaimStatus.DECLARE);
        return id;
    }

    private ResultActions cancel(Long id) throws Exception {
        return mockMvc.perform(post("/api/claims/" + id + "/cancel").contentType(MediaType.APPLICATION_JSON)
                .content("{\"motif\":\"Doublon\"}"));
    }

    private int countEvents(String topic, long claimId) {
        Map<String, Object> properties = KafkaTestUtils.consumerProps(broker, "count-" + UUID.randomUUID(), false);
        properties.put("auto.offset.reset", "earliest");
        int count = 0;
        try (KafkaConsumer<String, String> consumer =
                     new KafkaConsumer<>(properties, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(topic));
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> message : consumer.poll(Duration.ofMillis(300))) {
                    count += message.key().equals(String.valueOf(claimId)) ? 1 : 0;
                }
            }
        }
        return count;
    }

    private SinistreCreeEvent startedClaim() throws Exception {
        String key = UUID.randomUUID().toString();
        start(key).andExpect(status().isAccepted());
        ClaimFile claim = claims.findByIdempotencyKey(key).orElseThrow();
        return SinistreCreeEvent.racine(key, new SinistrePayload(claim.getId(), 3L, null, claim.getDateDeclaration(),
                claim.getDateSinistre(), "COLLISION", claim.getMontantDeclare(), null, null, null,
                "EN_ATTENTE_POLICE"));
    }

    private static SinistrePoliceValideeEvent validated(SinistreCreeEvent created) {
        return SinistrePoliceValideeEvent.depuis(created, created.sinistre()
                .avecPolice("insured@example.com", new BigDecimal("15000.00"), new BigDecimal("500.00")));
    }

    private static SinistreProvisionReserveeEvent reserved(SinistrePoliceValideeEvent validated) {
        return SinistreProvisionReserveeEvent.depuis(validated,
                validated.sinistre().avecProvision(new BigDecimal("3700.00")), 1L);
    }

    private ResultActions start(String key) throws Exception {
        return mockMvc.perform(post("/api/claims/new").header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(CLAIM));
    }

    private void send(String topic, Long claimId, Object event) throws Exception {
        kafkaTemplate.send(topic, claimId.toString(), jsonMapper.writeValueAsString(event)).get();
    }

    private void awaitStatus(Long claimId, ClaimStatus expected) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(claims.findById(claimId).orElseThrow().getStatut()).isEqualTo(expected));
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
