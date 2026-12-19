package ma.sinistrepro.policies.client;

import feign.FeignException;
import ma.sinistrepro.policies.service.RemoteServiceUnavailableException;

// Translates a failed Feign call, used by the circuit breaker fallbacks.
final class RemoteCallFailures {

    private RemoteCallFailures() {
    }

    static RuntimeException translate(String serviceName, Throwable cause) {
        // A 4xx is an answer, not an outage: passed on as is and never retried.
        if (cause instanceof FeignException.FeignClientException clientError) {
            return clientError;
        }
        return new RemoteServiceUnavailableException(serviceName, cause);
    }
}
