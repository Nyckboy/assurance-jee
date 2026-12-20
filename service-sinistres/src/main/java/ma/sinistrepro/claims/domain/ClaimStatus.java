package ma.sinistrepro.claims.domain;

/**
 * Life of a claim.
 *
 * <p>A claim created by the saga (POST /api/claims/new) starts in EN_ATTENTE_POLICE and reaches DECLARE once its
 * policy is checked and its provision is set aside, or ANNULE. A claim created synchronously starts in DECLARE.
 */
public enum ClaimStatus {
    EN_ATTENTE_POLICE,
    EN_ATTENTE_PROVISION,
    DECLARE,
    EN_EXPERTISE,
    INDEMNISE,
    REFUSE,
    ANNULE
}
