package ma.sinistrepro.policies.event;

import ma.sinistrepro.contratevent.commun.EnvelopeEvenement;

// A saga event built during a transaction, sent by SagaEventPublisher once that transaction has committed.
public record SagaMessage(String topic, EnvelopeEvenement event) {
}
