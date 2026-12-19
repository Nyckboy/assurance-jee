package ma.sinistrepro.policies.service;

// The Idempotency-Key header is too long.
public class InvalidIdempotencyKeyException extends RuntimeException {

    public InvalidIdempotencyKeyException(String message) {
        super(message);
    }
}
