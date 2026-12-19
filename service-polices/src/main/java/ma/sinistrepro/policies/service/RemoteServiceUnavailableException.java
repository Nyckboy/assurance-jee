package ma.sinistrepro.policies.service;

// A remote service is down, too slow, answers 5xx, is not registered in Eureka, or its circuit breaker is open.
public class RemoteServiceUnavailableException extends RuntimeException {

    public RemoteServiceUnavailableException(String serviceName, Throwable cause) {
        super(serviceName + " is unavailable", cause);
    }
}
