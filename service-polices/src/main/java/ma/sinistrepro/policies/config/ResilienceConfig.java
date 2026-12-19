package ma.sinistrepro.policies.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.resilience.annotation.EnableResilientMethods;

// Enables @Retryable (Spring Framework 7) on the Feign clients. The Circuit Breaker, TimeLimiter and timeouts
// are configured in config-repo/application.properties.
@Configuration
@EnableResilientMethods
public class ResilienceConfig {
}
