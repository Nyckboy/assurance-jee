package ma.sinistrepro.indemnities.enums;

public enum ProvisionStatus {
    // Montant mis de côté pour le sinistre.
    ACQUISE,
    // L'indemnité a été payée avec cette provision.
    CONSOMMEE,
    // Le sinistre est annulé ou refusé : le montant est revenu dans le fonds.
    LIBEREE
}
