package ma.sinistrepro.claims;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import ma.sinistrepro.claims.client.CoverageResponse;
import ma.sinistrepro.claims.client.PolicyClient;
import ma.sinistrepro.claims.client.PolicyResponse;
import ma.sinistrepro.claims.exception.PolicyServiceUnavailableException;
import ma.sinistrepro.claims.repository.ClaimFileRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Idempotent creation, correction, deletion, refusal and enriched view of a claim. */
@SpringBootTest
@EmbeddedKafka(
        // Small files: the default ones reserve about 1 GB per test class.
        brokerProperties = {"offsets.topic.num.partitions=1", "log.index.size.max.bytes=1048576"},
        partitions = 1, topics = {"claim-declared", "expertise-completed"},
        bootstrapServersProperty = "spring.kafka.bootstrap-servers")
class ClaimLifecycleApiTests {

    private static final String CLAIM = """
            {"policyId":3,"souscripteurEmail":"insured@example.com","dateSinistre":"2026-11-01",
             "type":"COLLISION","montantDeclare":4200.00}
            """;
    private static final String EXPERTISE = """
            {"expertNom":"Expert A","date":"2026-11-05","montantEstime":4000.00,"avis":"Choc avant"}
            """;
    private static final String REFUSAL = """
            {"motif":"Dommage exclu du contrat"}
            """;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ClaimFileRepository claimFileRepository;

    @MockitoBean
    private PolicyClient policyClient;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        when(policyClient.verifyCoverage(anyLong(), eq("COLLISION")))
                .thenReturn(new CoverageResponse(3L, "COLLISION", true, "Covered",
                        new BigDecimal("15000.00"), new BigDecimal("500.00")));
    }

    @Test
    void sameIdempotencyKeyReturnsTheFirstClaimAndRejectsAnotherRequest() throws Exception {
        String key = UUID.randomUUID().toString();
        long before = claimFileRepository.count();

        String location = declare(CLAIM, key).andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
        declare(CLAIM, key).andExpect(status().isOk()).andExpect(header().string("Location", location));
        declare(CLAIM.replace("4200.00", "9000.00"), key)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message", containsString("Idempotency-Key")));

        assertThat(claimFileRepository.count()).isEqualTo(before + 1);
        // The repeated requests did not call service-polices again.
        verify(policyClient, times(1)).verifyCoverage(3L, "COLLISION");
    }

    @Test
    void simultaneousRequestsWithTheSameKeyCreateOneClaim() throws Exception {
        String key = UUID.randomUUID().toString();
        long before = claimFileRepository.count();
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> answers = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(8)) {
            for (int caller = 0; caller < 8; caller++) {
                answers.add(executor.submit(() -> {
                    start.await();
                    return declare(CLAIM, key).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
        }

        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> answer : answers) {
            statuses.add(answer.get());
        }
        assertThat(statuses).containsOnly(200, 201);
        assertThat(statuses).filteredOn(status -> status == 201).hasSize(1);
        assertThat(claimFileRepository.count()).isEqualTo(before + 1);
    }

    @Test
    void declaredClaimCanBeCorrectedThenDeleted() throws Exception {
        String location = declareClaim();

        putJson(location, CLAIM.replace("4200.00", "5100.00"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.montantDeclare").value(5100.00));
        mockMvc.perform(get(location)).andExpect(jsonPath("$.montantDeclare").value(5100.00));
        putJson(location, CLAIM.replace("\"policyId\":3", "\"policyId\":4"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("policy of a claim")));

        mockMvc.perform(delete(location)).andExpect(status().isNoContent());
        mockMvc.perform(get(location)).andExpect(status().isNotFound());
    }

    @Test
    void correctedClaimMustStillBeCovered() throws Exception {
        when(policyClient.verifyCoverage(3L, "VOL"))
                .thenReturn(new CoverageResponse(3L, "VOL", false, "No matching guarantee", null, null));
        String location = declareClaim();

        putJson(location, CLAIM.replace("COLLISION", "VOL")).andExpect(status().isUnprocessableEntity());

        mockMvc.perform(get(location)).andExpect(jsonPath("$.type").value("COLLISION"));
    }

    @Test
    void assessedClaimCanNoLongerChangeButCanBeRefusedOnce() throws Exception {
        String location = declareClaim();
        postJson(location + "/refuse", REFUSAL).andExpect(status().isConflict());
        postJson(location + "/expertises", EXPERTISE).andExpect(status().isCreated());

        putJson(location, CLAIM).andExpect(status().isConflict());
        mockMvc.perform(delete(location)).andExpect(status().isConflict());
        postJson(location + "/refuse", "{\"motif\":\"\"}").andExpect(status().isBadRequest());

        postJson(location + "/refuse", REFUSAL)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statut").value("REFUSE"))
                .andExpect(jsonPath("$.motifRefus").value("Dommage exclu du contrat"));
        postJson(location + "/refuse", REFUSAL).andExpect(status().isConflict());
    }

    @Test
    void claimsCanBeFilteredByPolicy() throws Exception {
        declareClaim();
        postJson("/api/claims", CLAIM.replace("\"policyId\":3", "\"policyId\":77")).andExpect(status().isCreated());

        mockMvc.perform(get("/api/claims").param("policyId", "77"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].policyId").value(77));
    }

    @Test
    void claimDetailsIncludeItsExpertisesAndItsPolicy() throws Exception {
        when(policyClient.getPolicy(3L)).thenReturn(new PolicyResponse(3L, "insured@example.com", "AUTO",
                new BigDecimal("50000.00"), new BigDecimal("600.00"), LocalDate.of(2026, 1, 1), "ACTIVE", List.of()));
        String location = declareClaim();
        postJson(location + "/expertises", EXPERTISE).andExpect(status().isCreated());

        mockMvc.perform(get(location + "/details"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sinistre.statut").value("EN_EXPERTISE"))
                .andExpect(jsonPath("$.expertises[0].expertNom").value("Expert A"))
                .andExpect(jsonPath("$.police.typeCouverture").value("AUTO"))
                .andExpect(jsonPath("$.complet").value(true));
    }

    @Test
    void claimDetailsAreStillReturnedWithoutThePolicy() throws Exception {
        String location = declareClaim();
        when(policyClient.getPolicy(3L)).thenThrow(new PolicyServiceUnavailableException("down", null));

        mockMvc.perform(get(location + "/details"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sinistre.statut").value("DECLARE"))
                .andExpect(jsonPath("$.police").isEmpty())
                .andExpect(jsonPath("$.complet").value(false))
                .andExpect(jsonPath("$.avertissements[0]", containsString("service-polices")));
    }

    @Test
    void springHttpErrorsKeepTheirStatus() throws Exception {
        mockMvc.perform(get("/api/unknown")).andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/claims")).andExpect(status().isMethodNotAllowed());
    }

    private String declareClaim() throws Exception {
        return postJson("/api/claims", CLAIM).andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
    }

    private ResultActions declare(String body, String key) throws Exception {
        return mockMvc.perform(post("/api/claims").header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions postJson(String url, String body) throws Exception {
        return mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions putJson(String url, String body) throws Exception {
        return mockMvc.perform(put(url).contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
