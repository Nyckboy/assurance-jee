package ma.sinistrepro.policies.client;

import java.util.List;
import ma.sinistrepro.policies.service.RemoteServiceUnavailableException;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

// Resilience, outermost first: Retry (@Retryable) -> Circuit Breaker + TimeLimiter (Resilience4j) -> Feign timeouts.
@FeignClient(name = "service-sinistres", fallbackFactory = ClaimClientFallbackFactory.class)
public interface ClaimClient {

    @Retryable(
            includes = RemoteServiceUnavailableException.class,
            maxRetriesString = "${resilience.retry.max-retries:2}",
            delayString = "${resilience.retry.delay:500ms}",
            multiplierString = "${resilience.retry.multiplier:2}"
    )
    @GetMapping("/api/claims")
    List<ClaimSummary> findByPolicy(@RequestParam("policyId") Long policyId);
}
