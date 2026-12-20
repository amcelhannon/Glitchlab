package org.glitchlab.thresholds;

import java.util.OptionalDouble;

/**
 * Artistic settings for RGB split used by default and random parameter selection.
 * These ranges do not restrict mathematically valid manual settings.
 */
public record RGBSplitThresholds() {

    // Existing artistic values: minimum, preferred and maximum, in that order.
    private static final DoubleRange MAX_SHIFT_FRACTION =
            new DoubleRange(0.01, OptionalDouble.of(0.02), 0.05);

    // A full turn allows displacement in any direction; the preferred direction is right.
    private static final DoubleRange DIRECTION_DEGREES =
            new DoubleRange(0, OptionalDouble.of(0), 360);

    /**
     * Artistic range for the requested maximum displacement of each color channel,
     * expressed as a fraction of the corresponding image width or height.
     * Red and blue move in opposite directions; the actual shift may be smaller
     * than the requested maximum because of temporal variation.
     *
     * @return minimum, preferred and maximum requested displacement fractions
     */
    public DoubleRange shiftFraction() {
        return MAX_SHIFT_FRACTION;
    }

    /**
     * Artistic range for the direction in which red moves. Angles are measured
     * clockwise from the right in normalized image coordinates; blue moves in
     * the opposite direction. Zero and 360 degrees describe the same direction.
     *
     * @return minimum, preferred and maximum direction angles in degrees
     */
    public DoubleRange directionDegrees() {
        return DIRECTION_DEGREES;
    }
}
