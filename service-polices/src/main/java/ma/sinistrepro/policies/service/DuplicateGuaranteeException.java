package ma.sinistrepro.policies.service;

// A policy has at most one guarantee per libelle: coverage verification looks a guarantee up by its libelle.
public class DuplicateGuaranteeException extends RuntimeException {

    public DuplicateGuaranteeException(Long policyId, String libelle) {
        super("Policy " + policyId + " already has a guarantee " + libelle);
    }
}
