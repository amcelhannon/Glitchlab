package org.glitchlab.internal;

/**
 * Shared mathematical operations for continuous interpolation, independent of
 * random sampling, effect parameters and spatial motion.
 * See the developer guide, "Temporal curve utilities — Interpolation mathematics".
 */
public final class InterpolationMath {
    /**
     * First positive binary64 magnitude at which adjacent representable numbers
     * are a whole unit apart (2^52). Used by fractional phase and random time-step
     * interpolation; this is not an overflow or artistic limit. See Java's
     * Double.PRECISION and the developer guide, "Temporal curve utilities — Interpolation mathematics".
     */
    public static final double DOUBLE_FRACTIONAL_PRECISION_LIMIT = 0x1.0p52;

    // Coefficients of the cubic Hermite polynomial with endpoint values 0 and 1
    // and zero endpoint slopes. These are mathematical facts, not artistic settings.
    /** Quadratic coefficient of the unit cubic Hermite easing polynomial. */
    private static final int SMOOTHSTEP_QUADRATIC_COEFFICIENT = 3;
    /** Magnitude of the negative cubic coefficient of smoothstep. */
    private static final int SMOOTHSTEP_CUBIC_COEFFICIENT = 2;

    /**
     * Prevents instantiation of this stateless utility.
     * See the developer guide, "Temporal curve utilities — Interpolation mathematics".
     */
    private InterpolationMath() {}

    /**
     * Converts a normalized time or motion fraction into an eased progress value
     * using cubic smoothstep, 3t² − 2t³. The slope is zero at both endpoints.
     * Callers provide a finite fraction within the stated range; this method
     * does not clamp or validate it.
     * See the developer guide, "Temporal curve utilities — Interpolation mathematics".
     * @param fraction normalized progress in [0, 1]
     * @return eased progress in [0, 1]
     */
    public static double calculateSmoothstepProgress(double fraction) {
        return fraction * fraction * (SMOOTHSTEP_QUADRATIC_COEFFICIENT
                - SMOOTHSTEP_CUBIC_COEFFICIENT * fraction);
    }

    /**
     * Calculates the difference-based linear interpolation of two values in the
     * same units. Does not clamp, special-case endpoints or validate; callers
     * retain their own policies. Extreme finite endpoints may overflow the difference.
     * See the developer guide, "Temporal curve utilities — Interpolation mathematics".
     * @param start first finite value
     * @param end second finite value
     * @param progress finite normalized transition fraction in [0, 1]
     * @return interpolated value, subject to floating-point rounding
     */
    public static double interpolateLinearly(double start, double end, double progress) {
        return start + (end - start) * progress;
    }

    /**
     * Interpolates finite endpoints and limits rounding drift to their inclusive interval.
     * Like interpolateLinearly, this assumes a finite endpoint difference and normalized progress.
     * See the developer guide, "Temporal curve utilities — Interpolation mathematics".
     * @param start earlier value, in the same units as end
     * @param end later value
     * @param progress finite normalized transition fraction in [0, 1]
     * @return interpolated value bounded by the endpoints
     */
    public static double interpolateLinearlyWithinEndpoints(double start, double end, double progress) {
        return Math.clamp(interpolateLinearly(start, end, progress), Math.min(start, end), Math.max(start, end));
    }
    /**
     * Linearly blends finite scalar endpoints at a normalized fraction. Subtracting
     * opposite-sign endpoints of very large magnitude can overflow even though the
     * interpolated value is finite. In that case use the equivalent weighted sum.
     * Retain the usual difference-based arithmetic otherwise to preserve rounding.
     * This safeguards the interpolation, not any subsequent multiplication or sum.
     * See the developer guide, "Temporal curve utilities — Interpolation mathematics".
     * @param start finite earlier value
     * @param end finite later value
     * @param progress finite, normalized blend fraction in [0,1]
     * @return value bounded by the endpoints
     */
    public static double interpolateLinearlyWithoutOverflow(double start, double end, double progress) {
        if (Double.isFinite(end - start)) {
            return interpolateLinearlyWithinEndpoints(start, end, progress);
        }
        return Math.clamp(start * (1 - progress) + end * progress,
                Math.min(start, end), Math.max(start, end));
    }

    /** Angular period in degrees. */
    private static final double DEGREES_PER_TURN = 360.0;
    /** Maximum magnitude of a shortest circular arc in degrees. */
    private static final double DEGREES_PER_HALF_TURN = DEGREES_PER_TURN / 2;

    /**
     * Interpolates direction in degrees along the shortest circular arc. At an
     * exact half-turn tie, the sign of the original endpoint difference wins.
     * Identical directions retain their value (including 360); other intermediate
     * results wrap into [0,360). The caller supplies exact keyframe endpoints.
     * See the developer guide, "Temporal curve utilities — Interpolation mathematics".
     * @param start earlier direction in [0,360]
     * @param end later direction in [0,360]
     * @param progress eased transition fraction in [0,1]
     * @return interpolated direction in degrees
     */
    public static double interpolateAngleDegrees(double start, double end, double progress) {
        if (progress == 0 || start == end) return start;
        if (progress == 1) return end;
        double change = end - start;
        if (change > DEGREES_PER_HALF_TURN) change -= DEGREES_PER_TURN;
        else if (change < -DEGREES_PER_HALF_TURN) change += DEGREES_PER_TURN;
        double direction = (start + change * progress) % DEGREES_PER_TURN;
        return direction < 0 ? direction + DEGREES_PER_TURN : direction;
    }
}
