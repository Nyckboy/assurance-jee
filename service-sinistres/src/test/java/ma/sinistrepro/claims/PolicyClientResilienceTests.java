package ma.sinistrepro.claims;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import feign.FeignException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import ma.sinistrepro.claims.client.PolicyClient;
import ma.sinistrepro.claims.exception.PolicyServiceUnavailableException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Retry, Circuit Breaker and timeout on the real PolicyClient, against a local HTTP server that plays
 * service-polices. The settings are a small version of config-repo/application.properties, so the tests run fast.
 */
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "spring.cloud.openfeign.circuitbreaker.enabled=true",
        "spring.cloud.openfeign.client.config.default.read-timeout=300",
        "resilience4j.circuitbreaker.configs.default.sliding-window-size=4",
        "resilience4j.circuitbreaker.configs.default.minimum-number-of-calls=4",
        "resilience4j.circuitbreaker.configs.default.wait-duration-in-open-state=60s",
        "resilience4j.circuitbreaker.configs.default.ignore-exceptions=feign.FeignException$FeignClientException",
        "resilience.retry.max-retries=2",
        "resilience.retry.delay=10ms"
})
class PolicyClientResilienceTests {

    private static final String COVERED = """
            {"policyId":3,"claimType":"COLLISION","covered":true,"reason":"Covered","plafond":15000,"franchise":500}
            """;

    private static final AtomicInteger hits = new AtomicInteger();
    private static volatile int failures;
    private static volatile int failureStatus;
    private static volatile long delayMillis;
    private static final HttpServer server = startServer();

    @Autowired
    private PolicyClient policyClient;

    @Autowired
    private CircuitBreakerRegistry circuitBreakers;

    @DynamicPropertySource
    static void remoteService(DynamicPropertyRegistry registry) {
        registry.add("spring.cloud.openfeign.client.config.service-polices.url",
                () -> "http://localhost:" + server.getAddress().getPort());
    }

    @BeforeEach
    void reset() {
        hits.set(0);
        delayMillis = 0;
        circuitBreakers.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
    }

    @AfterAll
    static void stopServer() {
        server.stop(0);
    }

    @Test
    void temporaryErrorIsRecoveredByRetry() {
        failFirstCalls(1, 500);

        assertThat(policyClient.verifyCoverage(3L, "COLLISION").covered()).isTrue();
        assertThat(hits).hasValue(2);
    }

    @Test
    void unknownPolicyIsNotRetried() {
        failFirstCalls(Integer.MAX_VALUE, 404);

        assertThatThrownBy(() -> policyClient.verifyCoverage(3L, "COLLISION"))
                .isInstanceOf(FeignException.NotFound.class);
        assertThat(hits).hasValue(1);
    }

    @Test
    void slowServiceTimesOut() {
        failFirstCalls(0, 0);
        delayMillis = 1000;

        assertThatThrownBy(() -> policyClient.verifyCoverage(3L, "COLLISION"))
                .isInstanceOf(PolicyServiceUnavailableException.class);
        assertThat(hits).hasValue(3);
    }

    @Test
    void circuitOpensAfterRepeatedFailures() {
        failFirstCalls(Integer.MAX_VALUE, 500);

        for (int call = 0; call < 2; call++) {
            assertThatThrownBy(() -> policyClient.verifyCoverage(3L, "COLLISION"))
                    .isInstanceOf(PolicyServiceUnavailableException.class);
        }
        assertThatThrownBy(() -> policyClient.verifyCoverage(3L, "COLLISION"))
                .hasCauseInstanceOf(CallNotPermittedException.class);
        assertThat(hits).as("no call once the circuit is open").hasValue(4);
    }

    // The first calls answer the given status, the next ones succeed.
    private static void failFirstCalls(int count, int status) {
        failures = count;
        failureStatus = status;
    }

    private static HttpServer startServer() {
        try {
            HttpServer httpServer = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            httpServer.setExecutor(Executors.newCachedThreadPool());
            httpServer.createContext("/", exchange -> {
                boolean failing = hits.incrementAndGet() <= failures;
                try {
                    Thread.sleep(delayMillis);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
                byte[] body = (failing ? "{}" : COVERED).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(failing ? failureStatus : 200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            httpServer.start();
            return httpServer;
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
