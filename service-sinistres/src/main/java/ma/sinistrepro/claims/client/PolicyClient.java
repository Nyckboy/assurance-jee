package ma.sinistrepro.claims.client;

import ma.sinistrepro.claims.exception.PolicyServiceUnavailableException;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

// Resolves service-polices through Eureka instead of a fixed URL.
// Resilience, outermost first: Retry (@Retryable) -> Circuit Breaker + TimeLimiter (Resilience4j) -> Feign timeouts.
@FeignClient(name = "service-polices", fallbackFactory = PolicyClientFallbackFactory.class)
public interface PolicyClient {

    @Retryable(
            includes = PolicyServiceUnavailableException.class,
            maxRetriesString = "${resilience.retry.max-retries:2}",
            delayString = "${resilience.retry.delay:500ms}",
            multiplierString = "${resilience.retry.multiplier:2}"
    )
    @GetMapping("/api/policies/{policyId}/coverage")
    CoverageResponse verifyCoverage(
            @PathVariable("policyId") Long policyId,
            @RequestParam("claimType") String claimType
    );

    @Retryable(
            includes = PolicyServiceUnavailableException.class,
            maxRetriesString = "${resilience.retry.max-retries:2}",
            delayString = "${resilience.retry.delay:500ms}",
            multiplierString = "${resilience.retry.multiplier:2}"
    )
    @GetMapping("/api/policies/{policyId}")
    PolicyResponse getPolicy(@PathVariable("policyId") Long policyId);
}
