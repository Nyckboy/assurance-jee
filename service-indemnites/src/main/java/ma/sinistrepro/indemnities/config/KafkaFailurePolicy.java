package ma.sinistrepro.indemnities.config;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Failure policy of every Kafka listener: 3 attempts, 1 s apart, then the message is logged as an error
 * and abandoned so that the next one is processed. A message is never lost silently.
 */
@Configuration
public class KafkaFailurePolicy {

    private static final Logger LOGGER = LoggerFactory.getLogger(KafkaFailurePolicy.class);

    private static final long DELAY_MILLIS = 1000;
    private static final long RETRIES = 2;

    @Bean
    DefaultErrorHandler kafkaErrorHandler(JsonMapper jsonMapper) {
        return new DefaultErrorHandler(
                (message, exception) -> LOGGER.error(
                        "Message abandoned after {} attempts: topic={} partition={} offset={} eventId={}",
                        RETRIES + 1, message.topic(), message.partition(), message.offset(),
                        eventId(jsonMapper, message), exception),
                new FixedBackOff(DELAY_MILLIS, RETRIES));
    }

    private static String eventId(JsonMapper jsonMapper, ConsumerRecord<?, ?> message) {
        try {
            return jsonMapper.readTree(String.valueOf(message.value())).path("eventId").asString("none");
        } catch (JacksonException unreadable) {
            return "unreadable";
        }
    }
}
