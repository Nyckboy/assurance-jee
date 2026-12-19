package ma.sinistrepro.claims.exception;

import org.springframework.http.HttpStatus;

// 422: the Idempotency-Key was already used to create a claim with different data.
public class IdempotencyKeyReusedException extends ClaimsApiException {

    public IdempotencyKeyReusedException() {
        super(HttpStatus.UNPROCESSABLE_ENTITY,
                "This Idempotency-Key was already used with a different request", null);
    }
}
