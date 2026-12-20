package org.glitchlab.thresholds;

/**
 * Records the artistic random-selection policy for a boolean parameter.
 * Equal probability is independent of the exact-mode default, which the threshold
 * record supplies separately. Other states record unresolved policies and must not
 * be interpreted as approved random distributions. None restricts manual settings.
 */
public enum BooleanPreference {
    /** Enabling is acceptable; no preference over disabling or sampling probability is established. */
    ACCEPTABLE_ENABLED,
    /** Tentative equal weighting does not authorize automatic selection. */
    TENTATIVE_EQUAL,
    /** Equal probability of enabling and disabling has been approved for random selection. */
    EQUAL,
    /** No artistic preference has been established for either setting. */
    UNREVIEWED
}
