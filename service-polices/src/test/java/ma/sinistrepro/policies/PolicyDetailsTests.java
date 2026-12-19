package ma.sinistrepro.policies;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import ma.sinistrepro.policies.api.PolicyRequest;
import ma.sinistrepro.policies.domain.PolicyStatus;
import ma.sinistrepro.policies.service.PolicyService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * GET /api/policies/{id}/details through the real Feign clients, against a local HTTP server that plays
 * service-sinistres (/api/claims) and service-indemnites (/api/indemnities).
 */
@SpringBootTest(properties = {
        "spring.cloud.openfeign.circuitbreaker.enabled=true",
        "spring.cloud.openfeign.client.config.default.read-timeout=500",
        "resilience4j.circuitbreaker.configs.default.ignore-exceptions=feign.FeignException$FeignClientException",
        "resilience.retry.max-retries=2",
        "resilience.retry.delay=10ms"
})
class PolicyDetailsTests {

    private static final String CLAIMS = """
            [{"id":12,"policyId":3,"dateSinistre":"2026-11-20","type":"COLLISION","montantDeclare":4200.00,
              "montantRetenu":4000.00,"statut":"INDEMNISE","motifRefus":null},
             {"id":11,"policyId":3,"dateSinistre":"2026-10-02","type":"COLLISION","montantDeclare":900.00,
              "montantRetenu":0.00,"statut":"REFUSE","motifRefus":"Dommage exclu"},
             {"id":10,"policyId":3,"dateSinistre":"2026-09-01","type":"COLLISION","montantDeclare":2000.00,
              "montantRetenu":1800.00,"statut":"EN_EXPERTISE","motifRefus":null}]
            """;
    // Claim 12 is paid, 10 is only calculated, 11 has no indemnity.
    private static final String INDEMNITIES = """
            [{"id":7,"claimId":12,"montantCalcule":3500.00,"franchiseAppliquee":500.00,
              "dateVirement":"2026-11-22","statut":"PAYEE"},
             {"id":8,"claimId":10,"montantCalcule":1300.00,"franchiseAppliquee":500.00,
              "dateVirement":null,"statut":"CALCULEE"}]
            """;

    private static final List<String> requests = new CopyOnWriteArrayList<>();
    private static volatile Answer claims;
    private static volatile Answer indemnities;
    private static final HttpServer server = startServer();

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private PolicyService policyService;

    @Autowired
    private CircuitBreakerRegistry circuitBreakers;

    private MockMvc mockMvc;
    private Long policyId;

    @DynamicPropertySource
    static void remoteServices(DynamicPropertyRegistry registry) {
        String url = "http://localhost:" + server.getAddress().getPort();
        registry.add("spring.cloud.openfeign.client.config.service-sinistres.url", () -> url);
        registry.add("spring.cloud.openfeign.client.config.service-indemnites.url", () -> url);
    }

    @BeforeEach
    void setUp() {
        requests.clear();
        claims = new Answer(200, CLAIMS);
        indemnities = new Answer(200, INDEMNITIES);
        circuitBreakers.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
        policyId = policyService.createPolicy(new PolicyRequest("insured@example.com", "AUTO",
                new BigDecimal("50000.00"), new BigDecimal("600.00"), LocalDate.of(2026, 1, 1),
                PolicyStatus.ACTIVE)).id();
    }

    @AfterAll
    static void stopServer() {
        server.stop(0);
    }

    @Test
    void policyIsReturnedWithItsClaimsAndTheirIndemnities() throws Exception {
        mockMvc.perform(get("/api/policies/" + policyId + "/details"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.police.id").value(policyId))
                .andExpect(jsonPath("$.police.prime").value(600.00))
                .andExpect(jsonPath("$.sinistres", hasSize(3)))
                .andExpect(jsonPath("$.sinistres[0].statut").value("INDEMNISE"))
                .andExpect(jsonPath("$.sinistres[0].indemnite.montantCalcule").value(3500.00))
                .andExpect(jsonPath("$.sinistres[1].motifRefus").value("Dommage exclu"))
                .andExpect(jsonPath("$.sinistres[1].indemnite").isEmpty())
                .andExpect(jsonPath("$.sinistres[2].indemnite.statut").value("CALCULEE"))
                .andExpect(jsonPath("$.totalIndemnise").value(3500.00))
                .andExpect(jsonPath("$.complet").value(true))
                .andExpect(jsonPath("$.avertissements", hasSize(0)));

        assertThat(requests).hasSize(2);
        assertThat(requests.get(0)).isEqualTo("/api/claims?policyId=" + policyId);
        assertThat(requests.get(1)).startsWith("/api/indemnities?").contains("12", "11", "10");
    }

    @Test
    void policyWithoutClaimsDoesNotCallServiceIndemnites() throws Exception {
        claims = new Answer(200, "[]");

        mockMvc.perform(get("/api/policies/" + policyId + "/details"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sinistres", hasSize(0)))
                .andExpect(jsonPath("$.totalIndemnise").value(0))
                .andExpect(jsonPath("$.complet").value(true));

        assertThat(requests).hasSize(1);
    }

    @Test
    void claimsAreStillReturnedWhenServiceIndemnitesIsDown() throws Exception {
        indemnities = new Answer(503, "{}");

        mockMvc.perform(get("/api/policies/" + policyId + "/details"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sinistres", hasSize(3)))
                .andExpect(jsonPath("$.sinistres[0].indemnite").isEmpty())
                .andExpect(jsonPath("$.totalIndemnise").isEmpty())
                .andExpect(jsonPath("$.complet").value(false))
                .andExpect(jsonPath("$.avertissements[0]", containsString("service-indemnites")));

        assertThat(requests).as("1 claims call, then 3 attempts on indemnities").hasSize(4);
    }

    @Test
    void policyIsStillReturnedWhenServiceSinistresIsDown() throws Exception {
        claims = new Answer(500, "{}");

        mockMvc.perform(get("/api/policies/" + policyId + "/details"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.police.id").value(policyId))
                .andExpect(jsonPath("$.sinistres", hasSize(0)))
                .andExpect(jsonPath("$.complet").value(false))
                .andExpect(jsonPath("$.avertissements[0]", containsString("service-sinistres")));
    }

    @Test
    void unknownPolicyIsNotFound() throws Exception {
        mockMvc.perform(get("/api/policies/999999/details")).andExpect(status().isNotFound());
        assertThat(requests).isEmpty();
    }

    private record Answer(int status, String body) {
    }

    private static HttpServer startServer() {
        try {
            HttpServer httpServer = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            httpServer.setExecutor(Executors.newCachedThreadPool());
            httpServer.createContext("/api/claims", exchange -> send(exchange, claims));
            httpServer.createContext("/api/indemnities", exchange -> send(exchange, indemnities));
            httpServer.start();
            return httpServer;
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static void send(HttpExchange exchange, Answer answer) throws IOException {
        requests.add(URLDecoder.decode(exchange.getRequestURI().toString(), StandardCharsets.UTF_8));
        byte[] bytes = answer.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(answer.status(), bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
