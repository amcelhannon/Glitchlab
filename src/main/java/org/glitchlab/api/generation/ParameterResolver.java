package org.glitchlab.api.generation;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import org.glitchlab.api.generation.ParameterChoices.Key;
import org.glitchlab.api.generation.ParameterChoices.Mode;

/** Resolves one effect's choices in catalog order, using one shared random stream. */
final class ParameterResolver {
    /** Immutable default and per-key selection modes. */
    private final ParameterChoices choices;
    /** Exact-preference sampler that does not consume random draws. */
    private final ParameterSampler preferred;
    /** Sequential sampler shared across random fields. */
    private final ParameterSampler random;
    /** Keys consulted during the current resolution; detects irrelevant overrides. */
    private final Set<Key<?>> used = new HashSet<>();

    /**
     * Creates independent preferred and random sampling paths for this resolution.
     * Preferred and manual selections do not consume the random path's draws.
     * See the developer guide, "Generation and temporal mathematics — ParameterResolver".
     * @param choices immutable per-parameter selections
     * @param seed parameter-generation seed, independent of the rendering context
     * @param options uniform or preferred-weighted random policy
     */
    ParameterResolver(ParameterChoices choices, long seed, SamplingOptions options) {
        this.choices = Objects.requireNonNull(choices);
        Objects.requireNonNull(options);
        if (options.policy() == SamplingPolicy.EXACT_PREFERRED) {
            throw new IllegalArgumentException("Use preferred parameter choices instead of an exact random policy");
        }
        preferred = new ParameterSampler(seed, new SamplingOptions(SamplingPolicy.EXACT_PREFERRED));
        random = new ParameterSampler(seed, options);
    }

    /**
     * Resolves a complete automatic draw from an existing trajectory stream.
     * Each keyframe advances that same stream; preferred mode consumes no draws.
     * See the developer guide, "Generation and temporal mathematics — ParameterResolver".
     * @param stream existing sequential sampler, including its selection policy
     */
    ParameterResolver(ParameterSampler stream) {
        random = Objects.requireNonNull(stream);
        choices = stream.usesExactPreferredValues() ? ParameterChoices.preferred() : ParameterChoices.random();
        // All keys have the same mode; the other path is never used.
        preferred = stream;
    }

    /**
     * Resolves the selection mode and marks the key as consulted. This tracking
     * allows unused explicit overrides to be rejected after parameter resolution.
     * See the developer guide, "Generation and temporal mathematics — ParameterResolver".
     * @param key participating parameter key
     * @return effective preferred, random or manual selection mode
     */
    Mode resolveSelectionMode(Key<?> key) {
        used.add(key);
        return choices.selectionModeFor(key);
    }

    /**
     * Resolves a typed key using the same artistic sampling function for preferred and random choices.
     * See the developer guide, "Generation and temporal mathematics — ParameterResolver".
     * @param <T> Java value type associated with the key
     * @param key catalog-owned parameter key
     * @param sample function describing the field's approved artistic selection
     * @return manual, preferred or randomly selected value in the field's units
     */
    <T> T resolveParameterValue(Key<T> key, Function<ParameterSampler, T> sample) {
        return switch (resolveSelectionMode(key)) {
            case MANUAL -> choices.manualValue(key);
            case PREFERRED -> sample.apply(preferred);
            case RANDOM -> sample.apply(random);
        };
    }

    /** Reads a manual field after its selection mode has been checked.
     * @param <T> key value type
     * @param key manual parameter key
     * @return caller-supplied value
     */
    <T> T getManualValue(Key<T> key) { return choices.manualValue(key); }

    /** Exposes the existing stream for dependent automatic choices.
     * @return the random stream for explicitly coupled automatic choices
     */
    ParameterSampler getRandomSampler() { return random; }

    /**
     * Rejects overrides for keys not used by the chosen effect, rather than silently ignoring them.
     * See the developer guide, "Generation and temporal mathematics — ParameterResolver".
     * @throws IllegalArgumentException if a configured key does not belong to the effect
     */
    void validateAllOverridesUsed() {
        for (Key<?> key : choices.explicitKeys()) {
            if (!used.contains(key)) {
                throw new IllegalArgumentException("Parameter not used by this effect: " + key.name());
            }
        }
    }
}
