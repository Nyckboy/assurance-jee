package ma.sinistrepro.policies.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Needed by OutboxRelay. */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
