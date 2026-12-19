package ma.sinistrepro.indemnities.dto;

import java.math.BigDecimal;

public record ProvisionFundResponse(BigDecimal montantInitial, BigDecimal montantDisponible) {
}
