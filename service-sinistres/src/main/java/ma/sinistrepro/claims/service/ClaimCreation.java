package ma.sinistrepro.claims.service;

import ma.sinistrepro.claims.domain.ClaimFile;

// created is false when the Idempotency-Key was already used: claim is then the one created the first time.
public record ClaimCreation(ClaimFile claim, boolean created) {
}
