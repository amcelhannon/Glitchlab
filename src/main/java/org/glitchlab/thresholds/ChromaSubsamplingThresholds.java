package org.glitchlab.thresholds;

import org.glitchlab.effects.ChromaSubsamplingEffect.Mode;

import java.util.OptionalDouble;
 
/**
 * User-approved artistic ranges for automatic Chroma Subsampling settings,
 * separate from the technical limits of manual settings.
 * Automatic generation selects at least one active axis.
 */
public record ChromaSubsamplingThresholds() {
 
    // Minimum, preferred and maximum values, in that order.
    private static final DoubleRange ACTIVE_SPACING_FRACTION = new DoubleRange(0.04, OptionalDouble.of(0.10), 0.16);
    private static final DoubleRange STRENGTH = new DoubleRange(0.50, OptionalDouble.of(0.85), 1);
    private static final Mode PREFERRED_MODE = Mode.SHARP;

    /**
     * Block size as a fraction of the corresponding image dimension: width for
     * the horizontal axis and height for the vertical axis. This range applies
     * separately to each active axis. An inactive axis is represented by zero,
     * which the effect converts to a block size of one pixel along that axis.
     * Manual settings may also disable both axes, leaving the image unchanged.
     *
     * See the developer guide, "Ordinary effects — ChromaSubsamplingThresholds".
     * @return minimum, preferred and maximum active-axis block size fractions
     */
    public DoubleRange activeSpacingFraction() {
        return ACTIVE_SPACING_FRACTION;
    }

    /**
     * Fraction of the difference between original and block-average chroma to
     * apply. RGB channel limits may reduce the actual color change.
     *
     * See the developer guide, "Ordinary effects — ChromaSubsamplingThresholds".
     * @return minimum, preferred and maximum color blend strengths [0, 1]
     */
    public DoubleRange strength() {
        return STRENGTH;
    }

    /**
     * Preferred mode uses the containing block's average chroma. Interpolated
     * mode is also available and blends between neighboring block centers.
     *
     * @return preferred color transition mode
     */
    public Mode preferredMode() {
        return PREFERRED_MODE;
    }
}
