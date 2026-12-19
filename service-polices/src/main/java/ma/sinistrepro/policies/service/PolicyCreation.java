package ma.sinistrepro.policies.service;

import ma.sinistrepro.policies.api.PolicyResponse;

// created is false when the Idempotency-Key was already used: policy is then the one created the first time.
public record PolicyCreation(PolicyResponse policy, boolean created) {
}
