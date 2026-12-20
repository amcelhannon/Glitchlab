package org.glitchlab.api.generation;

import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * Provides approved artistic suggestions for combining ordinary effects.
 * The recommendations are optional guidance for a caller or user interface;
 * they do not select effects, constrain a stack, schedule events, or reorder steps.
 */
public final class EffectStackRecommendations {
    // These count ranges are artistic preferences, not technical pipeline limits.
    /** Approved advisory count range for subtle stacks. */
    private static final CountRecommendation SUBTLE_COUNT = countRange(1, 2);
    /** Approved advisory count range for typical stacks. */
    private static final CountRecommendation TYPICAL_COUNT = countRange(2, 3);
    /** Approved advisory count range for aggressive stacks. */
    private static final CountRecommendation AGGRESSIVE_COUNT = countRange(4, 6);
    /** Extreme stacks have no recommended count bounds. */
    private static final CountRecommendation EXTREME_COUNT =
            new CountRecommendation(OptionalInt.empty(), OptionalInt.empty());

    /** Approved pairwise ordering suggestions, not a mandatory ordering. */
    private static final List<OrderPreference> PREFERRED_ORDER_PAIRS = List.of(
            new OrderPreference(EffectCatalog.COMPRESSION_ARTIFACT, EffectCatalog.SCANLINES),
            new OrderPreference(EffectCatalog.CHROMA_SUBSAMPLING, EffectCatalog.RGB_SPLIT),
            new OrderPreference(EffectCatalog.COMPRESSION_ARTIFACT, EffectCatalog.BLOCK_CORRUPTION),
            new OrderPreference(EffectCatalog.SIGNAL_DROPOUT, EffectCatalog.DEAD_PIXEL));

    /**
     * Prevents instantiation of this immutable recommendation utility.
     * See the developer guide, "Generation and temporal mathematics — EffectStackRecommendations".
     */
    private EffectStackRecommendations() { }

    /** Qualitative intensity of a combined stack, not a measured pixel-strength value. */
    public enum Intensity {
        /** Light combined treatment. */
        SUBTLE,
        /** Ordinary combined treatment. */
        TYPICAL,
        /** Strong combined treatment. */
        AGGRESSIVE,
        /** Unbounded artistic recommendation. */
        EXTREME
    }

    /**
     * Optional inclusive recommended counts of concurrently applied effects.
     * An absent endpoint expresses no recommendation for that endpoint.
     *
     * @param minimum recommended lower count, if any
     * @param maximum recommended upper count, if any
     */
    public record CountRecommendation(OptionalInt minimum, OptionalInt maximum) {
        /**
         * Validates the recommendation, without enforcing it on any stack.
         * See the developer guide, "Generation and temporal mathematics — EffectStackRecommendations".
         * @param minimum optional nonnegative lower count
         * @param maximum optional nonnegative upper count
         * @throws NullPointerException if either optional is null
         * @throws IllegalArgumentException if a count is negative or the bounds are reversed
         */
        public CountRecommendation {
            Objects.requireNonNull(minimum, "minimum");
            Objects.requireNonNull(maximum, "maximum");
            if (minimum.orElse(0) < 0 || maximum.orElse(0) < 0
                    || (minimum.isPresent() && maximum.isPresent()
                    && minimum.getAsInt() > maximum.getAsInt())) {
                throw new IllegalArgumentException("Invalid recommended effect counts");
            }
        }
    }

    /**
     * Describes a recommendation for the number of effects active together.
     * See the developer guide, "Generation and temporal mathematics — EffectStackRecommendations".
     * @param intensity desired qualitative combined intensity
     * @return optional inclusive count bounds, with no bounds for EXTREME
     * @throws NullPointerException if intensity is null
     */
    public static CountRecommendation recommendedSimultaneousEffectCount(Intensity intensity) {
        return switch (Objects.requireNonNull(intensity, "intensity")) {
            case SUBTLE -> SUBTLE_COUNT;
            case TYPICAL -> TYPICAL_COUNT;
            case AGGRESSIVE -> AGGRESSIVE_COUNT;
            case EXTREME -> EXTREME_COUNT;
        };
    }

    /**
     * Constructs a recommendation with both inclusive count bounds present.
     * See the developer guide, "Generation and temporal mathematics — EffectStackRecommendations".
     * @param minimum recommended lower count
     * @param maximum recommended upper count
     * @return validated count recommendation
     */
    private static CountRecommendation countRange(int minimum, int maximum) {
        return new CountRecommendation(OptionalInt.of(minimum), OptionalInt.of(maximum));
    }

    /**
     * A preference for one effect to precede another when both are present.
     * References the still-image catalog rather than temporal profiles because
     * ordering advice does not require any trajectory or activation behavior.
     *
     * @param before effect preferably applied earlier in the stack
     * @param after effect preferably applied later in the stack
     */
    public record OrderPreference(EffectDefinition<?> before, EffectDefinition<?> after) {
        /**
         * Validates a preference between two distinct effect definitions.
         * See the developer guide, "Generation and temporal mathematics — EffectStackRecommendations".
         * @param before earlier effect definition
         * @param after later effect definition
         * @throws NullPointerException if either definition is null
         * @throws IllegalArgumentException if both definitions are the same instance
         */
        public OrderPreference {
            Objects.requireNonNull(before, "before");
            Objects.requireNonNull(after, "after");
            if (before == after) {
                throw new IllegalArgumentException("An order preference needs two distinct effects");
            }
        }
    }

    /**
     * Supplies the four approved pairwise ordering suggestions.
     * See the developer guide, "Generation and temporal mathematics — EffectStackRecommendations".
     * @return immutable list of preferences, not a complete stack ordering
     */
    public static List<OrderPreference> preferredEffectOrderPairs() {
        return PREFERRED_ORDER_PAIRS;
    }
}
