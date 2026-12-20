package org.glitchlab.thresholds;

import org.glitchlab.effects.ChromaticSmearEffect.Direction;

import java.util.OptionalDouble;

/**
 * User-approved artistic ranges for Chromatic Smear, not limits on manual settings.
 * The length range describes the requested maximum, before temporal variation.
 */
public record ChromaticSmearThresholds() {

    // Minimum, preferred and maximum values, in that order.
    private static final DoubleRange LENGTH_FRACTION = new DoubleRange(0.03, OptionalDouble.of(0.08), 0.18);
    private static final DoubleRange STRENGTH = new DoubleRange(0.35, OptionalDouble.of(0.85), 1.0);
    private static final Direction PREFERRED_DIRECTION = Direction.RIGHT;

    /**
     * Requested maximum trail length as a fraction of the image width for left,
     * right and bidirectional smears, or image height for up and down smears.
     * The effect varies the actual length smoothly over time, between 80% and 100%
     * of the requested maximum (the upper endpoint is not reached by the random value).
     * In bidirectional mode this length applies separately to each side of the pixel.
     *
     * @return minimum, preferred and maximum trail length fractions
     */
    public DoubleRange lengthFraction() {
        return LENGTH_FRACTION;
    }

    /**
     * Fraction of the original color differences (chroma) blended toward the trail's
     * weighted average. RGB channel limits may reduce the actual color change.
     *
     * See the developer guide, "Ordinary effects — ChromaticSmearThresholds".
     * @return minimum, preferred and maximum color-blending fractions
     */
    public DoubleRange strength() {
        return STRENGTH;
    }

    /**
     * Preferred direction of color travel. All five directions are available;
     * bidirectional smearing operates horizontally in both directions.
     *
     * @return the preferred smear direction
     */
    public Direction preferredDirection() {
        return PREFERRED_DIRECTION;
    }
}
