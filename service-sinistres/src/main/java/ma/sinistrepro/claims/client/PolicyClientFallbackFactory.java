package ma.sinistrepro.claims.client;

import feign.FeignException;
import ma.sinistrepro.claims.exception.PolicyServiceUnavailableException;
import org.springframework.cloud.openfeign.FallbackFactory;
import org.springframework.stereotype.Component;

@Component
public class PolicyClientFallbackFactory implements FallbackFactory<PolicyClient> {

    @Override
    public PolicyClient create(Throwable cause) {
        return new PolicyClient() {
            @Override
            public CoverageResponse verifyCoverage(Long policyId, String claimType) {
                throw translate(cause);
            }

            @Override
            public PolicyResponse getPolicy(Long policyId) {
                throw translate(cause);
            }
        };
    }

    private static RuntimeException translate(Throwable cause) {
        // A 4xx is a business answer (unknown policy...): passed on as is and never retried.
        if (cause instanceof FeignException.FeignClientException clientError) {
            return clientError;
        }
        // 5xx, timeout, connection refused, no instance or open circuit: the service is unavailable.
        return new PolicyServiceUnavailableException("Policy verification unavailable", cause);
    }
}
