package ma.sinistrepro.policies;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import ma.sinistrepro.policies.repository.PolicyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** Idempotent creations: Idempotency-Key on policies, one guarantee per libelle. */
@SpringBootTest
class PolicyCreationTests {

    private static final String POLICY = """
            {"souscripteurEmail":"insured@example.com","typeCouverture":"AUTO","montantCouvert":50000.00,
             "prime":600.00,"dateEffet":"2026-01-01","statut":"ACTIVE"}
            """;
    private static final String GUARANTEE = """
            {"libelle":"COLLISION","plafond":15000.00,"franchise":500.00}
            """;

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private PolicyRepository policyRepository;

    private MockMvc mockMvc;
    private long policiesBefore;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        policiesBefore = policyRepository.count();
    }

    @Test
    void sameKeyAndSameRequestReturnTheFirstPolicy() throws Exception {
        String key = UUID.randomUUID().toString();
        String location = create(POLICY, key).andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");

        // 600 and 600.00 are the same premium.
        create(POLICY.replace("600.00", "600"), key)
                .andExpect(status().isOk())
                .andExpect(header().string("Location", location));

        assertThat(policyRepository.count()).isEqualTo(policiesBefore + 1);
    }

    @Test
    void sameKeyWithAnotherRequestIsRejected() throws Exception {
        String key = UUID.randomUUID().toString();
        create(POLICY, key).andExpect(status().isCreated());

        create(POLICY.replace("600.00", "700.00"), key).andExpect(status().isUnprocessableEntity());

        assertThat(policyRepository.count()).isEqualTo(policiesBefore + 1);
    }

    @Test
    void withoutKeyEveryRequestCreatesAPolicy() throws Exception {
        create(POLICY, null).andExpect(status().isCreated());
        create(POLICY, null).andExpect(status().isCreated());

        assertThat(policyRepository.count()).isEqualTo(policiesBefore + 2);
    }

    @Test
    void tooLongKeyIsABadRequest() throws Exception {
        create(POLICY, "k".repeat(101)).andExpect(status().isBadRequest());
    }

    @Test
    void simultaneousRequestsWithTheSameKeyCreateOnePolicy() throws Exception {
        String key = UUID.randomUUID().toString();
        int callers = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> answers = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(callers)) {
            for (int caller = 0; caller < callers; caller++) {
                answers.add(executor.submit(() -> {
                    start.await();
                    return create(POLICY, key).andReturn().getResponse().getStatus();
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
        assertThat(policyRepository.count()).isEqualTo(policiesBefore + 1);
    }

    @Test
    void aPolicyHasOneGuaranteePerLibelle() throws Exception {
        String location = create(POLICY, null).andReturn().getResponse().getHeader("Location");
        postJson(location + "/guarantees", GUARANTEE).andExpect(status().isCreated());

        postJson(location + "/guarantees", GUARANTEE.replace("COLLISION", "collision"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409));
    }

    @Test
    void malformedJsonIsABadRequest() throws Exception {
        postJson("/api/policies", "{not json")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Malformed JSON request body"));
    }

    private ResultActions create(String body, String key) throws Exception {
        var request = post("/api/policies").contentType(MediaType.APPLICATION_JSON).content(body);
        return mockMvc.perform(key == null ? request : request.header("Idempotency-Key", key));
    }

    private ResultActions postJson(String url, String body) throws Exception {
        return mockMvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
