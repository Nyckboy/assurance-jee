package ma.sinistrepro.indemnities.messaging;

import ma.sinistrepro.contratevent.police.SinistrePoliceValideeEvent;
import ma.sinistrepro.contratevent.sinistre.SinistreAnnuleEvent;
import ma.sinistrepro.indemnities.service.ProvisionService;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

// Faits de la saga d'un sinistre. Les échecs suivent KafkaFailurePolicy.
@Component
public class ClaimSagaConsumer {

    private static final String GROUP = "${spring.application.name}";

    private final JsonMapper jsonMapper;
    private final ProvisionService provisionService;

    public ClaimSagaConsumer(JsonMapper jsonMapper, ProvisionService provisionService) {
        this.jsonMapper = jsonMapper;
        this.provisionService = provisionService;
    }

    @KafkaListener(topics = SinistrePoliceValideeEvent.TOPIC, groupId = GROUP)
    public void onPoliceValidee(String message) {
        provisionService.reserver(jsonMapper.readValue(message, SinistrePoliceValideeEvent.class));
    }

    @KafkaListener(topics = SinistreAnnuleEvent.TOPIC, groupId = GROUP)
    public void onSinistreAnnule(String message) {
        provisionService.liberer(jsonMapper.readValue(message, SinistreAnnuleEvent.class));
    }
}
