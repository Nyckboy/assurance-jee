package ma.sinistrepro.claims.event;

import ma.sinistrepro.claims.service.ClaimSagaService;
import ma.sinistrepro.contratevent.indemnite.SinistreProvisionRefuseeEvent;
import ma.sinistrepro.contratevent.indemnite.SinistreProvisionReserveeEvent;
import ma.sinistrepro.contratevent.police.SinistrePoliceRefuseeEvent;
import ma.sinistrepro.contratevent.police.SinistrePoliceValideeEvent;
import ma.sinistrepro.contratevent.sinistre.SinistreAnnuleEvent;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

// Facts published by the other services, and the cancellations. Failures follow KafkaFailurePolicy.
@Component
public class ClaimSagaListener {

    private static final String GROUP = "${spring.application.name}";

    private final JsonMapper jsonMapper;
    private final ClaimSagaService sagaService;

    public ClaimSagaListener(JsonMapper jsonMapper, ClaimSagaService sagaService) {
        this.jsonMapper = jsonMapper;
        this.sagaService = sagaService;
    }

    @KafkaListener(topics = SinistrePoliceValideeEvent.TOPIC, groupId = GROUP)
    public void onPolicyValidated(String message) {
        sagaService.onPolicyValidated(jsonMapper.readValue(message, SinistrePoliceValideeEvent.class));
    }

    @KafkaListener(topics = SinistrePoliceRefuseeEvent.TOPIC, groupId = GROUP)
    public void onPolicyRefused(String message) {
        sagaService.onPolicyRefused(jsonMapper.readValue(message, SinistrePoliceRefuseeEvent.class));
    }

    @KafkaListener(topics = SinistreProvisionReserveeEvent.TOPIC, groupId = GROUP)
    public void onProvisionReserved(String message) {
        sagaService.onProvisionReserved(jsonMapper.readValue(message, SinistreProvisionReserveeEvent.class));
    }

    @KafkaListener(topics = SinistreAnnuleEvent.TOPIC, groupId = GROUP)
    public void onCancelled(String message) {
        sagaService.onCancelled(jsonMapper.readValue(message, SinistreAnnuleEvent.class));
    }

    @KafkaListener(topics = SinistreProvisionRefuseeEvent.TOPIC, groupId = GROUP)
    public void onProvisionRefused(String message) {
        sagaService.onProvisionRefused(jsonMapper.readValue(message, SinistreProvisionRefuseeEvent.class));
    }
}
