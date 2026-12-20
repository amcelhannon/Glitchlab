package org.glitchlab.api.generation;

import java.util.Objects;

import org.glitchlab.internal.ParameterValidation;

/**
 * Selection policy and configurable probability for explicitly preferred categories.
 * Equal-choice rules are handled separately by the parameter resolver.
 *
 * @param policy numeric and categorical selection policy
 * @param preferredChoiceProbability probability in [0, 1], used only for weighted categories
 */
public record SamplingOptions(SamplingPolicy policy, double preferredChoiceProbability) {
    // Inherited default; the original reason for selecting 70% is undocumented.
    private static final double DEFAULT_PREFERRED_CHOICE_PROBABILITY = 0.70;

    /**
     * Creates options with a non-null policy and a valid probability.
     *
     * See the developer guide, "Generation and temporal mathematics — SamplingOptions".
     * @param policy selection policy
     * @param preferredChoiceProbability finite probability in [0, 1]
     * @throws NullPointerException if policy is null
     * @throws IllegalArgumentException if the probability is non-finite or outside [0, 1]
     */
    public SamplingOptions {
        Objects.requireNonNull(policy, "policy");
        if (!ParameterValidation.isNormalizedValue(preferredChoiceProbability)) {
            throw new IllegalArgumentException("Preferred probability must be in [0,1]");
        }
    }

    /**
     * Creates options with the inherited 70% preferred categorical probability.
     *
     * See the developer guide, "Generation and temporal mathematics — SamplingOptions".
     * @param policy selection policy
     */
    public SamplingOptions(SamplingPolicy policy) {
        this(policy, DEFAULT_PREFERRED_CHOICE_PROBABILITY);
    }

    /**
     * Supplies the existing default policy for randomized parameter selection.
     *
     * See the developer guide, "Generation and temporal mathematics — SamplingOptions".
     * @return preferred-weighted options with the default categorical probability
     */
    public static SamplingOptions defaults() {
        return new SamplingOptions(SamplingPolicy.PREFERRED);
    }
}
