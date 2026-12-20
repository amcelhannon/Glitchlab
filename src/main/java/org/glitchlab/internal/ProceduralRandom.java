package org.glitchlab.internal;

/**
 * Generates repeatable random values directly from a seed, object identifier and property identifier.
 * Time-varying values also use elapsed time. No previous random values are stored, so effects
 * can request their random values for any video frame without processing earlier frames.
 * This is intended for artistic effects, not cryptographic security or statistically proven
 * independence between properties.
 */
public final class ProceduralRandom {
    // Distinct offsets distinguish the feature, property and time identifiers before XOR.
    // Their exact selection for Glitch Lab is undocumented; the sources below establish
    // mathematical origins or prior use, not proof of where the original code was obtained.

    // floor(2^64 * (sqrt(5) - 1) / 2); used by SplitMix64, Sebastiano Vigna (2015).
    // https://prng.di.unimi.it/splitmix64.c
    /** Feature identifier offset; the SplitMix64 golden-ratio constant, not a state increment. */
    private static final long FEATURE_OFFSET = 0x9e3779b97f4a7c15L;

    // Neely's Number, documented in SquidLib's CrossHash.Lightning (Eben Howard,
    // Tommy Ettinger and contributors): a base-29 text value, truncated to 64 bits
    // and rotated right by 42 bits. See the README mathematical attributions for the derivation.
    // https://github.com/yellowstonegames/SquidLib/blob/7457c5b5292a68a90267a23de95cd7c6165eb919/squidlib-util/src/main/java/squidpony/squidmath/CrossHash.java
    /** Property identifier offset; the documented SquidLib Neely number. */
    private static final long PROPERTY_OFFSET = 0x632be59bd9b4e019L;

    // floor(2^64 / g), where g is the positive solution of g^4 = g + 1.
    // See Martin Roberts' generalized golden-ratio sequences and SquidLib's DiverRNG.
    // This is only an offset here, not a quasirandom sequence increment.
    // https://extremelearning.com.au/unreasonable-effectiveness-of-quasirandom-sequences/
    // https://github.com/yellowstonegames/SquidLib/blob/7457c5b5292a68a90267a23de95cd7c6165eb919/squidlib-util/src/main/java/squidpony/squidmath/DiverRNG.java
    /** Time-step identifier offset; generalized golden-ratio constant. */
    private static final long TIME_OFFSET = 0xd1b54a32d192ed03L;

    // David Stafford's Mix13 algorithm (2011): experimentally selected shifts and
    // multipliers make consecutive integers produce very different bit patterns.
    // Original formula and selection method:
    // https://zimbry.blogspot.com/2011/09/better-bit-mixing-improving-on.html
    // Also used as the output-mixing step of SplitMix64 (not the entire generator):
    // https://prng.di.unimi.it/splitmix64.c
    /** First multiplication in Stafford Mix13, modulo 2 to the 64th power. */
    private static final long FIRST_MIX_MULTIPLIER = 0xbf58476d1ce4e5b9L;
    /** Second multiplication in Stafford Mix13, modulo 2 to the 64th power. */
    private static final long SECOND_MIX_MULTIPLIER = 0x94d049bb133111ebL;
    /** Unsigned right shift before the first Mix13 multiplication. */
    private static final int FIRST_MIX_SHIFT = 30;
    /** Unsigned right shift before the second Mix13 multiplication. */
    private static final int SECOND_MIX_SHIFT = 27;
    /** Final unsigned right shift of Mix13. */
    private static final int FINAL_MIX_SHIFT = 31;

    // Source for the golden-ratio constant and the 53-bit conversion:
    // https://github.com/openjdk/jdk11u-dev/blob/master/src/java.base/share/classes/java/util/SplittableRandom.java
    // A double has 53 bits of precision. At 2^52, adjacent doubles are one whole
    // number apart; fractional time-step positions can no longer be represented.
    // Reject positions at or above that boundary to retain fractional interpolation.
    // This is a floating-point precision limit, not a long integer overflow limit.
    /** Number of significant binary64 bits, including the implicit leading bit. */
    private static final int DOUBLE_PRECISION_BITS = 53;
    /** Low hash bits discarded to retain a 53-bit unsigned integer. */
    private static final int DISCARDED_BITS = Long.SIZE - DOUBLE_PRECISION_BITS;
    /** Reciprocal of 2 to the 53rd power; maps the retained bits into [0,1). */
    private static final double RANDOM_SCALE = 1.0 / (1L << DOUBLE_PRECISION_BITS);

    /**
     * Prevents creation of instances of this utility class.
     * See the developer guide, "Shared resources and effect contracts — ProceduralRandom".
     */
    private ProceduralRandom() {}

    /**
     * Returns the same random value in [0, 1) for the same seed, feature ID and property ID.
     * A feature ID identifies the object being randomized, such as a pixel, row or block.
     * A property ID identifies which characteristic of that object is being randomized,
     * such as brightness or displacement. Both IDs are chosen by the calling effect.
     * Time is fixed at step zero, so the value does not change between video frames.
     *
     * See the developer guide, "Shared resources and effect contracts — ProceduralRandom".
     * @param seed identifies the random pattern
     * @param featureId identifies the object being randomized
     * @param propertyId identifies the random property of that object
     * @return repeatable random value in [0, 1)
     */
    public static double stableRandom(long seed, long featureId, long propertyId) {
        return randomAtTimeStep(seed, featureId, propertyId, 0);
    }

    /**
     * Returns a random value in [0, 1) that changes smoothly over time.
     * Frequency specifies how many random control values occur per second, not the video
     * frame rate. A control value is a random number assigned to a numbered time step.
     * Between steps, we blend the two surrounding values so the effect changes smoothly
     * instead of jumping. Zero frequency keeps the value fixed at time step zero.
     *
     * See the developer guide, "Shared resources and effect contracts — ProceduralRandom".
     * @param seed identifies the random pattern
     * @param featureId identifies the object being randomized
     * @param propertyId identifies the random property of that object
     * @param time elapsed seconds, finite and nonnegative
     * @param frequency random control values per second, finite and nonnegative
     * @return smoothly changing random value in [0, 1)
     * @throws IllegalArgumentException if time or frequency is negative or nonfinite,
     *         or their product is too large to retain fractional time-step precision
     */
    public static double smoothRandom(long seed, long featureId, long propertyId,
                                      double time, double frequency) {
        if (!Double.isFinite(time) || time < 0) {
            throw new IllegalArgumentException("Elapsed time must be finite and nonnegative");
        }
        if (!Double.isFinite(frequency) || frequency < 0) {
            throw new IllegalArgumentException("Random control frequency must be finite and nonnegative");
        }

        // Seconds multiplied by control values per second gives elapsed time in control steps.
        return smoothRandomAtControlPosition(seed, featureId, propertyId, time * frequency);
    }

    /**
     * Interpolates the same seeded control values at an explicit accumulated control position.
     * A position of 3.25, for example, blends the seeded values at steps 3 and 4
     * using smoothstep at fraction 0.25. Unlike a repeating sine wave, each numbered
     * step has its own random address. Do not discard the whole part with modulo one.
     * A zero frequency during scheduled playback holds the accumulated position,
     * which need not be step zero. No random-generator state or frame history is needed.
     * See the developer guide, "Shared resources and effect contracts — ProceduralRandom".
     * @param seed repeatable random pattern identifier
     * @param featureId randomized feature identifier
     * @param propertyId randomized property identifier
     * @param timeStepPosition finite nonnegative control position below 2^52
     * @return smoothly interpolated random fraction in [0, 1)
     * @throws IllegalArgumentException if the control position is invalid
     */
    private static double smoothRandomAtControlPosition(long seed, long featureId, long propertyId,
            double timeStepPosition) {
        if (!Double.isFinite(timeStepPosition) || timeStepPosition < 0
                || timeStepPosition >= InterpolationMath.DOUBLE_FRACTIONAL_PRECISION_LIMIT) {
            throw new IllegalArgumentException("Random control position exceeds supported fractional precision");
        }

        // The whole part identifies the preceding control step; the fractional part
        // describes how far we have moved toward the next step. Blend their random values.
        long timeStep = (long) timeStepPosition;
        double fraction = timeStepPosition - timeStep;
        double first = randomAtTimeStep(seed, featureId, propertyId, timeStep);
        double second = randomAtTimeStep(seed, featureId, propertyId, timeStep + 1);

        double weight = InterpolationMath.calculateSmoothstepProgress(fraction);
        return InterpolationMath.interpolateLinearly(first, second, weight);
    }

    /**
     * Evaluates a signed random control value at an accumulated (possibly fractional) step.
     * This is the same seeded sequence as smoothSignedRandom; only the source of
     * the control position changes. A variable frequency uses the time integral.
     * See the developer guide, "Temporal curve utilities — Integrated frequency".
     * @param seed repeatable random pattern identifier
     * @param featureId randomized feature identifier
     * @param propertyId randomized property identifier
     * @param controlPosition finite nonnegative accumulated control intervals below 2^52
     * @return smoothly interpolated signed fraction in [-1, 1)
     * @throws IllegalArgumentException if the control position is invalid
     */
    public static double smoothSignedRandomAtControlPosition(long seed, long featureId, long propertyId,
            double controlPosition) {
        return toSignedFraction(smoothRandomAtControlPosition(seed, featureId, propertyId, controlPosition));
    }

    /**
     * Returns a repeatable signed random fraction for a fixed property, such as displacement.
     * Uses the same random value as stableRandom, mapped from [0, 1) to [-1, 1).
     * See the developer guide, "Shared resources and effect contracts — ProceduralRandom".
     * @param seed identifies the random pattern
     * @param featureId identifies the object being randomized
     * @param propertyId identifies the random property of that object
     * @return signed fraction in [-1, 1), where zero represents no change
     */
    public static double stableSignedRandom(long seed, long featureId, long propertyId) {
        return toSignedFraction(stableRandom(seed, featureId, propertyId));
    }

    /**
     * Returns a signed random fraction that changes smoothly over time.
     * Maps the value returned by smoothRandom to [-1, 1), using the same inputs.
     * Negative and positive values can represent opposite directions of movement.
     * See the developer guide, "Shared resources and effect contracts — ProceduralRandom".
     * @param seed identifies the random pattern
     * @param featureId identifies the object being randomized
     * @param propertyId identifies the random property of that object
     * @param time elapsed seconds, finite and nonnegative
     * @param frequency new random values per second, finite and nonnegative
     * @return signed fraction in [-1, 1), where zero represents no change
     * @throws IllegalArgumentException if time or frequency is negative or nonfinite,
     *         or their product is too large to retain fractional time-step precision
     */
    public static double smoothSignedRandom(long seed, long featureId, long propertyId,
                                            double time, double frequency) {
        return toSignedFraction(smoothRandom(seed, featureId, propertyId, time, frequency));
    }


    /**
     * Generates the random value for a numbered time step without rendering earlier steps.
     *
     * See the developer guide, "Shared resources and effect contracts — ProceduralRandom".
     * @param seed identifies the random pattern
     * @param featureId identifies the object being randomized
     * @param propertyId identifies the random property of that object
     * @param timeStep integer time-step identifier
     * @return repeatable random value in [0, 1)
     */
    private static double randomAtTimeStep(long seed, long featureId, long propertyId, long timeStep) {
        // Scramble the seed, feature ID, property ID and time step separately, then
        // combine them with XOR and scramble again. The same inputs always give
        // the same result because none of these operations depends on earlier calls.
        // Offsets distinguish the roles of the identifiers before mixing. They cannot
        // prevent all collisions: equal mixed values cancel when combined with XOR.
        // Stafford's Mix13 and the offsets are credited at their declarations.
        // The exact combination is specific to Glitch Lab and has not been statistically
        // validated; the original reason for selecting these offsets remains undocumented.
        long bits = mixBits(mixBits(seed)
                ^ mixBits(featureId + FEATURE_OFFSET)
                ^ mixBits(propertyId + PROPERTY_OFFSET)
                ^ mixBits(timeStep + TIME_OFFSET));

        // Convert the scrambled bits into the actual random value returned to the caller.
        // Keep 53 bits (double precision), then divide by 2^53 to obtain a value in [0, 1).
        // This conversion follows Java's SplittableRandom; see the constants above.
        return (bits >>> DISCARDED_BITS) * RANDOM_SCALE;
    }

    /**
     * Scrambles a 64-bit integer so that a small change to the input tends to change many output bits.
     * Each unsigned right shift moves high bits into lower positions; XOR combines them.
     * Multiplication spreads changes through the integer. Overflow is intentional:
     * Java retains only the lowest 64 bits. The exact constants belong to Stafford's
     * variant 13 formula, not to any artistic setting.
     *
     * See the developer guide, "Shared resources and effect contracts — ProceduralRandom".
     * @param value integer to scramble
     * @return mixed 64-bit integer
     */
    private static long mixBits(long value) {
        // Stafford's Mix13 (2011); see the cited constants and the README mathematical attributions.
        value = (value ^ (value >>> FIRST_MIX_SHIFT)) * FIRST_MIX_MULTIPLIER;
        value = (value ^ (value >>> SECOND_MIX_SHIFT)) * SECOND_MIX_MULTIPLIER;
        return value ^ (value >>> FINAL_MIX_SHIFT);
    }

    /**
     * Converts a random fraction to a signed fraction for motion or brightness changes.
     * See the developer guide, "Shared resources and effect contracts — ProceduralRandom".
     * @param randomFraction value returned by stableRandom or smoothRandom, in [0, 1)
     * @return signed fraction in [-1, 1), with zero representing no change
     */
    private static double toSignedFraction(double randomFraction) {
        // Doubling expands the interval to [0, 2); subtracting one centers it at zero.
        // This is a linear change of range, not another random-number generation step.
        return 2 * randomFraction - 1;
    }
}
