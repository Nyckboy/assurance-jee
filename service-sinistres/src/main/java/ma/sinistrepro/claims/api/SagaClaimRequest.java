package ma.sinistrepro.claims.api;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.LocalDate;

// Body of POST /api/claims/new. No email: it belongs to service-polices, which adds it along the way.
public record SagaClaimRequest(
        @NotNull @Positive Long policyId,
        @NotNull @PastOrPresent LocalDate dateSinistre,
        @NotBlank String type,
        @NotNull @DecimalMin(value = "0.0", inclusive = false) BigDecimal montantDeclare) {
}
