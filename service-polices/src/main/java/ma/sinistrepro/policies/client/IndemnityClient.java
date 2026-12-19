package ma.sinistrepro.policies.client;

import java.util.List;
import ma.sinistrepro.policies.service.RemoteServiceUnavailableException;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

// Resilience, outermost first: Retry (@Retryable) -> Circuit Breaker + TimeLimiter (Resilience4j) -> Feign timeouts.
@FeignClient(name = "service-indemnites", fallbackFactory = IndemnityClientFallbackFactory.class)
public interface IndemnityClient {

    @Retryable(
            includes = RemoteServiceUnavailableException.class,
            maxRetriesString = "${resilience.retry.max-retries:2}",
            delayString = "${resilience.retry.delay:500ms}",
            multiplierString = "${resilience.retry.multiplier:2}"
    )
    @GetMapping("/api/indemnities")
    List<IndemnitySummary> findByClaims(@RequestParam("claimIds") List<Long> claimIds);
}
