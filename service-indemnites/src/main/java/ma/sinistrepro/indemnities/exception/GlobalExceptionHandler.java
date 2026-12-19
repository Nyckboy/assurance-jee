package ma.sinistrepro.indemnities.exception;

import feign.FeignException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(
            ResourceNotFoundException exception) {

        return buildResponse(HttpStatus.NOT_FOUND, exception.getMessage());
    }

    @ExceptionHandler(ResourceConflictException.class)
    public ResponseEntity<Map<String, Object>> handleResourceConflict(
            ResourceConflictException exception) {

        return buildResponse(HttpStatus.CONFLICT, exception.getMessage());
    }


    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleBadRequest(
            IllegalArgumentException exception) {

        return buildResponse(HttpStatus.BAD_REQUEST, exception.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(
            MethodArgumentNotValidException exception) {

        Map<String, String> errors = new LinkedHashMap<>();

        exception.getBindingResult().getFieldErrors().forEach(error ->
                errors.put(error.getField(), error.getDefaultMessage())
        );

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", HttpStatus.BAD_REQUEST.value());
        body.put("error", "Validation failed");
        body.put("messages", errors);

        return ResponseEntity.badRequest().body(body);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, Object>> handleConflict(
            DataIntegrityViolationException exception) {

        return buildResponse(
                HttpStatus.CONFLICT,
                "Une indemnité existe déjà pour ce sinistre ou les données violent une contrainte."
        );
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<Map<String, Object>> handleConcurrentChange(
            OptimisticLockingFailureException exception) {

        return buildResponse(
                HttpStatus.CONFLICT,
                "L'indemnité vient d'être modifiée par une autre opération. Relisez-la puis réessayez."
        );
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadableMessage(
            HttpMessageNotReadableException exception) {

        return buildResponse(
                HttpStatus.BAD_REQUEST,
                "Le format des données envoyées est invalide."
        );
    }

    // Service distant indisponible après les retries, ou Circuit Breaker ouvert.
    @ExceptionHandler(RemoteServiceUnavailableException.class)
    public ResponseEntity<Map<String, Object>> handleRemoteServiceUnavailable(
            RemoteServiceUnavailableException exception) {

        return buildResponse(
                HttpStatus.SERVICE_UNAVAILABLE,
                exception.getMessage() + " Réessayez plus tard."
        );
    }

    @ExceptionHandler(FeignException.class)
    public ResponseEntity<Map<String, Object>> handleFeignException(
            FeignException exception) {

        int remoteStatus = exception.status();

        if (remoteStatus == 404) {
            return buildResponse(
                    HttpStatus.NOT_FOUND,
                    "La ressource demandée est introuvable dans un microservice distant."
            );
        }

        if (remoteStatus == 400) {
            return buildResponse(
                    HttpStatus.BAD_REQUEST,
                    "Les données envoyées à un microservice distant sont invalides."
            );
        }

        if (remoteStatus == 409) {
            return buildResponse(
                    HttpStatus.CONFLICT,
                    "Un conflit a été détecté dans un microservice distant."
            );
        }

        return buildResponse(
                HttpStatus.BAD_GATEWAY,
                "Un microservice distant est indisponible ou a rencontré une erreur."
        );
    }
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleGeneralException(
            Exception exception) {

        // Les erreurs HTTP de Spring (URL inconnue, méthode non autorisée...) gardent leur statut.
        if (exception instanceof ErrorResponse errorResponse) {
            return buildResponse(
                    HttpStatus.valueOf(errorResponse.getStatusCode().value()),
                    errorResponse.getBody().getDetail()
            );
        }

        return buildResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Une erreur interne est survenue."
        );
    }

    private ResponseEntity<Map<String, Object>> buildResponse(
            HttpStatus status,
            String message) {

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("message", message);

        return ResponseEntity.status(status).body(body);
    }
}