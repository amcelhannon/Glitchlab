package org.glitchlab.api.generation;

import org.glitchlab.internal.InterpolationMath;

/**
 * Defines how a value progresses between adjacent keyframes as time advances.
 * LINEAR changes the value at a constant rate, SMOOTH eases in and out, and HOLD
 * retains the earlier value until the next keyframe takes effect.
 * Effect-specific transitions determine how this progress changes parameters.
 * See the developer guide, "Temporal curve utilities — Interpolation mathematics",
 * for the smoothstep derivation and graphs.
 */
public enum InterpolationMode {
    /** Constant rate of transition. */
    LINEAR,
    /** Cubic easing with zero endpoint slopes. */
    SMOOTH,
    /** Retain the earlier value until the next keyframe. */
    HOLD;

    /**
     * Converts the fraction of time elapsed between two keyframes into the
     * fraction of the transition to apply to their values. LINEAR preserves
     * the time fraction, SMOOTH slows the transition near both ends, and
     * HOLD retains the starting value. The caller handles exact keyframe
     * boundaries, so HOLD returns zero here even at the upper endpoint.
     * See the developer guide, "Temporal curve utilities — Interpolation mathematics".
     * @param timeFraction normalized elapsed time in [0, 1]
     * @return fraction of the value transition in [0, 1]
     */
    public double calculateInterpolationProgress(double timeFraction) {
        return switch (this) {
            case LINEAR -> timeFraction;
            // Cubic smoothstep: 3t² - 2t³, with zero slope at both endpoints.
            case SMOOTH -> InterpolationMath.calculateSmoothstepProgress(timeFraction);
            case HOLD -> 0;
        };
    }

    /**
     * Calculates the average interpolation progress over the elapsed portion of an interval.
     * Integrating the eased progress and dividing by the elapsed fraction gives
     * u/2 for LINEAR and u²(1-u/2) for SMOOTH. HOLD contributes no transition.
     * At zero elapsed time the limiting average is zero.
     * See the developer guide, "Temporal curve utilities — Integrated frequency".
     * @param elapsedFraction normalized elapsed time in [0, 1]
     * @return average transition progress from the interval start through elapsedFraction
     */
    public double calculateAverageInterpolationProgress(double elapsedFraction) {
        return switch (this) {
            case HOLD -> 0;
            case LINEAR -> elapsedFraction / 2;
            case SMOOTH -> elapsedFraction * elapsedFraction * (1 - elapsedFraction / 2);
        };
    }

}
