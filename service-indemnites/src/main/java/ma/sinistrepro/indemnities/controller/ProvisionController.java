package ma.sinistrepro.indemnities.controller;

import ma.sinistrepro.indemnities.dto.ProvisionFundResponse;
import ma.sinistrepro.indemnities.dto.ProvisionResponse;
import ma.sinistrepro.indemnities.service.ProvisionService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

// Lecture seule : les provisions ne changent que par les événements de la saga et les paiements.
@RestController
@RequestMapping("/api/indemnities/provisions")
public class ProvisionController {

    private final ProvisionService provisionService;

    public ProvisionController(ProvisionService provisionService) {
        this.provisionService = provisionService;
    }

    @GetMapping
    public List<ProvisionResponse> getProvisions() {
        return provisionService.getProvisions();
    }

    @GetMapping("/fund")
    public ProvisionFundResponse getFund() {
        return provisionService.getFund();
    }

    @GetMapping("/claims/{claimId}")
    public ProvisionResponse getProvisionByClaimId(@PathVariable Long claimId) {
        return provisionService.getProvisionByClaimId(claimId);
    }
}
