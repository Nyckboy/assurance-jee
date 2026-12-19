package ma.sinistrepro.claims.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

// Body of POST /api/claims/{id}/refuse and /cancel.
public record RefusalRequest(@NotBlank @Size(max = 500) String motif) {
}
