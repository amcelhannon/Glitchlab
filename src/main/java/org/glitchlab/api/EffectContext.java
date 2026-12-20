package org.glitchlab.api;

import java.util.Objects;
import java.util.OptionalDouble;
import org.glitchlab.internal.InterpolationMath;

/**
 * Immutable renderer context. The seed determines repeatable random choices;
 * elapsed time is measured from the effect's own clock, including its initial offset.
 * An optional integrated cycle position describes variable-frequency motion without
 * requiring previous frames. Other effects continue to use elapsed time directly.
 * @param seed determines repeatable random choices
 * @param elapsedTimeSeconds finite nonnegative renderer-local elapsed seconds
 * @param accumulatedCycles optional signed integrated cycles (control intervals for Jitter),
 *                          excluding renderer-specific seeded phase offsets
 */
public record EffectContext(long seed, double elapsedTimeSeconds, OptionalDouble accumulatedCycles) {

    /**
     * Validates renderer time and an optional integrated position. The fractional
     * precision limit is shared with the existing phase and procedural random calculations.
     * See the developer guide, "Temporal curve utilities — Integrated frequency".
     * @param seed repeatable renderer seed
     * @param elapsedTimeSeconds finite nonnegative renderer-local elapsed seconds
     * @param accumulatedCycles optional finite signed cycle position below 2^52 in magnitude
     * @throws NullPointerException if accumulatedCycles is null
     * @throws IllegalArgumentException if time or integrated position is invalid
     */
    public EffectContext {
        Objects.requireNonNull(accumulatedCycles, "accumulatedCycles");
        if (!Double.isFinite(elapsedTimeSeconds) || elapsedTimeSeconds < 0) {
            throw new IllegalArgumentException("Elapsed time must be finite and nonnegative");
        }
        if (accumulatedCycles.isPresent()) {
            double position = accumulatedCycles.getAsDouble();
            if (!Double.isFinite(position) || Math.abs(position) >= InterpolationMath.DOUBLE_FRACTIONAL_PRECISION_LIMIT) {
                throw new IllegalArgumentException("Integrated cycle position exceeds fractional precision");
            }
        }
    }

    /**
     * Creates an ordinary invocation context with no integrated phase override.
     * @param seed repeatable renderer seed
     * @param elapsedTimeSeconds finite nonnegative renderer-local elapsed seconds
     * @throws IllegalArgumentException if elapsed time is invalid
     */
    public EffectContext(long seed, double elapsedTimeSeconds) {
        this(seed, elapsedTimeSeconds, OptionalDouble.empty());
    }

    /**
     * Returns total accumulated cycles (or random control intervals), not merely
     * the fractional phase within the current cycle. For variable frequency the
     * factory supplies the integral of frequency over elapsed time; multiplying
     * the current frequency by elapsed time would incorrectly assume it never changed.
     * Without an integral, direct calls and previews use the original multiplication.
     * The renderer validates its own usable range and adds any seeded phase offset.
     * See the developer guide, "Temporal curve utilities — Integrated frequency".
     * @param frequencyHz current finite frequency in cycles or control intervals per second;
     *                    used only when no integrated position is present
     * @return signed cycle position, including whole cycles
     */
    public double calculateAccumulatedCycles(double frequencyHz) {
        return accumulatedCycles.orElse(frequencyHz * elapsedTimeSeconds);
    }
}
