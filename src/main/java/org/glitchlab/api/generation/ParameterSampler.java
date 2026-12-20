package org.glitchlab.api.generation;

import java.util.OptionalDouble;
import java.util.Random;

import org.glitchlab.internal.InterpolationMath;
import org.glitchlab.thresholds.BooleanPreference;
import org.glitchlab.thresholds.DoubleRange;
import org.glitchlab.thresholds.IntRange;

/**
 * Mutable, package-private stream for selecting artistic parameter values.
 * Each selection advances the same seeded stream when randomness is needed.
 * The caller's selection order therefore matters; this is not the renderer's
 * address-based procedural randomness. Ordinary artistic ranges retain their original arithmetic; extreme real
 * ranges use scaled or overflow-safe arithmetic.
 */
final class ParameterSampler {
    /** Bit selecting the horizontal axis. */
    private static final int HORIZONTAL_AXIS_MASK = 1;
    /** Bit selecting the vertical axis. */
    private static final int VERTICAL_AXIS_MASK = 2;
    /** Bitwise union selecting both axes. */
    private static final int BOTH_AXES_MASK = HORIZONTAL_AXIS_MASK | VERTICAL_AXIS_MASK;

    /** Seeded sequential random stream for parameter generation. */
    private final Random random;
    /** Artistic policy governing how this stream selects values. */
    private final SamplingOptions options;

    /**
     * Creates an independent stream for a single parameter-resolution operation.
     *
     * See the developer guide, "Generation and temporal mathematics — ParameterSampler".
     * @param seed seed supplied to Java's 48-bit-state Random generator
     * @param options selection policy and preferred categorical probability
     */
    ParameterSampler(long seed, SamplingOptions options) {
        // Retain the Java SE 21 Random algorithm and established draw order.
        random = new Random(seed);
        this.options = options;
    }

    /**
     * Reports whether the caller requested deterministic preferred settings.
     *
     * See the developer guide, "Generation and temporal mathematics — ParameterSampler".
     * @return true when choices use preferences or documented fallbacks
     */
    boolean usesExactPreferredValues() {
        return options.policy() == SamplingPolicy.EXACT_PREFERRED;
    }

    /**
     * Draws the next uniform real value from the shared stream.
     *
     * See the developer guide, "Generation and temporal mathematics — ParameterSampler".
     * @return pseudorandom value in [0, 1)
     */
    double nextUniformFraction() {
        return random.nextDouble();
    }

    /**
     * Selects a real value within an artistic range. A fixed range consumes no draw.
     * Without a preference, exact selection uses the midpoint and random selection is uniform.
     *
     * See the developer guide, "Generation and temporal mathematics — ParameterSampler".
     * @param range artistic bounds and optional mode, in the parameter's units
     * @return selected value in the parameter's units
     */
    double sampleDouble(DoubleRange range) {
        double minimum = range.minimum();
        double maximum = range.maximum();
        if (minimum == maximum) {
            return minimum;
        }
        if (usesExactPreferredValues()) {
            return range.preferred().orElse(InterpolationMath.interpolateLinearlyWithoutOverflow(minimum, maximum, 0.5));
        }
        double probability = nextUniformFraction();
        if (options.policy() == SamplingPolicy.UNIFORM || range.preferred().isEmpty()) {
            return InterpolationMath.interpolateLinearlyWithoutOverflow(minimum, maximum, probability);
        }
        return calculateTriangularQuantile(minimum, range.preferred().getAsDouble(), maximum, probability);
    }

    /**
     * Inverts the cumulative distribution of a triangular density with a specified mode.
     *
     * See the developer guide, "Generation and temporal mathematics — ParameterSampler".
     * @param minimum lower endpoint
     * @param mode most probable location of the continuous density, possibly an endpoint
     * @param maximum upper endpoint, strictly greater than minimum
     * @param probability uniform quantile in [0, 1)
     * @return triangularly distributed value in the same units as the endpoints
     */
    private static double calculateTriangularQuantile(double minimum, double mode, double maximum, double probability) {
        // Standard inverse CDF; see Steven P. Millard, EnvStats, The Triangular Distribution (mathematical
        // reference, not evidence of code reuse). Preserve the original operation order.
        double width = maximum - minimum;
        // Preserve ordinary-range arithmetic. Extreme magnitudes require scaling.
        double leftProduct = width * (mode - minimum);
        double rightProduct = width * (maximum - mode);
        if (!Double.isFinite(width) || !Double.isFinite(leftProduct) || !Double.isFinite(rightProduct)
                || (mode > minimum && leftProduct < Double.MIN_NORMAL)
                || (maximum > mode && rightProduct < Double.MIN_NORMAL)) {
            int exponent = Math.getExponent(Math.max(Math.abs(minimum), Math.abs(maximum)));
            double scaledMinimum = Math.scalb(minimum, -exponent);
            double scaledMode = Math.scalb(mode, -exponent);
            double scaledMaximum = Math.scalb(maximum, -exponent);
            double split = (scaledMode - scaledMinimum) / (scaledMaximum - scaledMinimum);
            double fraction = probability < split ? Math.sqrt(probability * split)
                    : 1 - Math.sqrt((1 - probability) * (1 - split));
            return InterpolationMath.interpolateLinearlyWithoutOverflow(minimum, maximum, fraction);
        }
        double split = (mode - minimum) / width;
        // The area to the left of the mode determines which quadratic branch to invert.
        if (probability < split) {
            return minimum + Math.sqrt(probability * width * (mode - minimum));
        }
        return maximum - Math.sqrt((1 - probability) * width * (maximum - mode));
    }

    /**
     * Selects an integer from inclusive artistic bounds. Preferred-weighted selection
     * rounds a continuous triangular sample, so its discrete bins are not all equal widths.
     *
     * See the developer guide, "Generation and temporal mathematics — ParameterSampler".
     * @param range integer bounds and optional preferred integer
     * @return selected integer, or the lower middle integer for an absent exact preference
     */
    int sampleInteger(IntRange range) {
        int minimum = range.minimum();
        int maximum = range.maximum();
        if (usesExactPreferredValues() || minimum == maximum) {
            // Widen before subtraction to avoid overflow even across the entire int range.
            return range.preferred().orElse((int) ((long) minimum + ((long) maximum - minimum) / 2));
        }
        if (options.policy() == SamplingPolicy.UNIFORM || range.preferred().isEmpty()) {
            // Random's upper bound is exclusive; widening permits Integer.MAX_VALUE + 1.
            return (int) random.nextLong(minimum, (long) maximum + 1);
        }
        return (int) Math.round(calculateTriangularQuantile(minimum, range.preferred().getAsInt(), maximum, nextUniformFraction()));
    }

    /**
     * Selects an enum constant using the current categorical policy. In weighted mode,
     * all non-preferred constants share the remaining probability equally.
     *
     * See the developer guide, "Generation and temporal mathematics — ParameterSampler".
     * @param <E> enum type
     * @param preferred non-null preferred constant
     * @param values full nonempty values() array in declaration order, including preferred
     * @return selected enum constant
     */
    <E extends Enum<E>> E sampleCategory(E preferred, E[] values) {
        if (usesExactPreferredValues() || values.length == 1) {
            return preferred;
        }
        if (options.policy() == SamplingPolicy.UNIFORM) {
            return values[random.nextInt(values.length)];
        }
        if (nextUniformFraction() < options.preferredChoiceProbability()) {
            return preferred;
        }
        // Draw from the shorter list conceptually formed by removing the preferred ordinal.
        int alternative = random.nextInt(values.length - 1);
        if (alternative >= preferred.ordinal()) {
            alternative++;
        }
        return values[alternative];
    }

    /**
     * Selects a boolean with an established preference; uniform mode ignores that preference.
     *
     * See the developer guide, "Generation and temporal mathematics — ParameterSampler".
     * @param preferred preferred boolean value
     * @return selected boolean
     */
    boolean samplePreferredBoolean(boolean preferred) {
        if (usesExactPreferredValues()) {
            return preferred;
        }
        if (options.policy() == SamplingPolicy.UNIFORM) {
            return random.nextBoolean();
        }
        return nextUniformFraction() < options.preferredChoiceProbability() ? preferred : !preferred;
    }

    /**
     * Selects a boolean without a weighted preference. Both random modes use equal probability.
     *
     * See the developer guide, "Generation and temporal mathematics — ParameterSampler".
     * @param fallback documented exact-mode value, not necessarily an artistic preference
     * @return fallback in exact mode, otherwise a random boolean
     */
    boolean sampleEqualProbabilityBoolean(boolean fallback) {
        return usesExactPreferredValues() ? fallback : random.nextBoolean();
    }

    /**
     * Applies an explicitly approved random boolean policy and the threshold's separate
     * deterministic default. Equal selection is independent of categorical weighting.
     * See the developer guide, "Generation and temporal mathematics — ParameterSampler".
     * @param preference artistic random-selection policy from the threshold record
     * @param preferredModeDefault default used for exact preferred selection
     * @return the default in exact mode, or a fair random boolean
     * @throws IllegalArgumentException if no random-selection policy has been approved
     */
    boolean sampleBoolean(BooleanPreference preference, boolean preferredModeDefault) {
        if (preference != BooleanPreference.EQUAL) {
            throw new IllegalArgumentException("Boolean random-selection policy is not established: " + preference);
        }
        return sampleEqualProbabilityBoolean(preferredModeDefault);
    }

    /**
     * Selects a magnitude, then draws a separate sign in either random mode.
     *
     * See the developer guide, "Generation and temporal mathematics — ParameterSampler".
     * @param range nonnegative magnitude bounds in the parameter's units
     * @return selected signed value; exact mode returns the nonnegative magnitude
     */
    double sampleSignedMagnitude(DoubleRange range) {
        double magnitude = sampleDouble(range);
        return usesExactPreferredValues() || random.nextBoolean() ? magnitude : -magnitude;
    }

    /**
     * Selects a circular coordinate whose endpoints represent the same direction.
     * Weighted selection centers a symmetric triangular offset on the preference.
     *
     * See the developer guide, "Generation and temporal mathematics — ParameterSampler".
     * @param range one full circular period in the parameter's angular units, or a fixed value;
     *              intermediate arithmetic must be numerically safe
     * @return selected angle, wrapped to the period in weighted mode
     */
    double sampleCircularAngle(DoubleRange range) {
        double preferred = range.preferred().orElse(range.minimum());
        if (usesExactPreferredValues()) {
            return preferred;
        }
        if (options.policy() == SamplingPolicy.UNIFORM) {
            return sampleDouble(range);
        }
        if (range.minimum() == range.maximum()) {
            return preferred;
        }
        double halfPeriod = (range.maximum() - range.minimum()) / 2;
        double offset = sampleDouble(new DoubleRange(-halfPeriod, OptionalDouble.of(0), halfPeriod));
        double period = 2 * halfPeriod;
        // Wrap a negative remainder back into the period; Java % alone retains its sign.
        double remainder = (preferred + offset - range.minimum()) % period;
        return range.minimum() + (remainder < 0 ? remainder + period : remainder);
    }

    /**
     * Selects a nonempty combination of the horizontal and vertical axes.
     * Both random policies choose equally among the three valid masks.
     *
     * See the developer guide, "Generation and temporal mathematics — ParameterSampler".
     * @return horizontal (1), vertical (2), or both (3); exact mode uses both as a fallback
     */
    int sampleNonemptyAxisMask() {
        // The three nonzero two-bit masks are consecutive integers.
        return usesExactPreferredValues() ? BOTH_AXES_MASK : HORIZONTAL_AXIS_MASK + random.nextInt(BOTH_AXES_MASK);
    }
}
