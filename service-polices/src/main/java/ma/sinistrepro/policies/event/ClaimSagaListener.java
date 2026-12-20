package ma.sinistrepro.policies.event;

import ma.sinistrepro.contratevent.sinistre.SinistreConfirmeEvent;
import ma.sinistrepro.contratevent.sinistre.SinistreCreeEvent;
import ma.sinistrepro.policies.service.ClaimPolicyCheckService;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

// Facts published by service-sinistres during the claim saga. Failures follow KafkaFailurePolicy.
@Component
public class ClaimSagaListener {

    private static final String GROUP = "${spring.application.name}";

    private final JsonMapper jsonMapper;
    private final ClaimPolicyCheckService policyCheckService;

    public ClaimSagaListener(JsonMapper jsonMapper, ClaimPolicyCheckService policyCheckService) {
        this.jsonMapper = jsonMapper;
        this.policyCheckService = policyCheckService;
    }

    @KafkaListener(topics = SinistreCreeEvent.TOPIC, groupId = GROUP)
    public void onClaimCreated(String message) {
        policyCheckService.onClaimCreated(jsonMapper.readValue(message, SinistreCreeEvent.class));
    }

    @KafkaListener(topics = SinistreConfirmeEvent.TOPIC, groupId = GROUP)
    public void onClaimConfirmed(String message) {
        policyCheckService.onClaimConfirmed(jsonMapper.readValue(message, SinistreConfirmeEvent.class));
    }
}
