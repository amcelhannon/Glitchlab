package org.glitchlab.thresholds;

import java.util.OptionalDouble;
import java.util.OptionalInt;

// Java ColorModel.getRGBdefault() defines the 8-bit RGB channel range.
import static org.glitchlab.internal.ARGB.MAX_CHANNEL_VALUE;

/**
 * Artistic settings for Noise used by default and random parameter selection.
 * These ranges do not restrict mathematically valid manual settings.
 */
public record NoiseThresholds() {

    // Each range lists the minimum, preferred and maximum values, in that order.
    private static final IntRange BLOCK_ROW_COUNT = new IntRange(80, OptionalInt.of(120), 175);
    // Original brightness-change thresholds were measured on the 0–255 RGB scale.
    // Divide by the maximum channel value to preserve the exact approved fractions.
    private static final DoubleRange MAX_BRIGHTNESS_CHANGE = new DoubleRange(
            15 / (double) MAX_CHANNEL_VALUE,
            OptionalDouble.of(25 / (double) MAX_CHANNEL_VALUE),
            85 / (double) MAX_CHANNEL_VALUE);
    private static final DoubleRange BLOCK_ACTIVATION_PROBABILITY =
            new DoubleRange(0.10, OptionalDouble.of(0.30), 0.70);
    private static final DoubleRange BLEND_STRENGTH =
            new DoubleRange(0.35, OptionalDouble.of(0.65), 1.0);
    private static final BooleanPreference COLOR_BLOCK_PREFERENCE = BooleanPreference.EQUAL;
    private static final boolean DEFAULT_ALLOW_COLOR_BLOCKS = false;

    /**
     * Requested number of block rows across the image height.
     * During rendering, the count is capped at the image height in pixels.
     *
     * @return minimum, preferred and maximum block row counts
     */
    public IntRange blockRowCount() {
        return BLOCK_ROW_COUNT;
    }

    /**
     * Maximum random brightness adjustment to the average block color,
     * expressed as a fraction of the RGB channel range [0, 1].
     * Averaging and solid-color replacement can still change individual pixels
     * by more than this amount.
     *
     * @return minimum, preferred and maximum brightness-change fractions
     */
    public DoubleRange maxBrightnessChange() {
        return MAX_BRIGHTNESS_CHANGE;
    }

    /**
     * Probability of affecting each block [0, 1].
     * This controls the chance of selecting a block, not the exact fraction
     * of the image that will be affected.
     *
     * @return minimum, preferred and maximum block activation probabilities
     */
    public DoubleRange blockActivationProbability() {
        return BLOCK_ACTIVATION_PROBABILITY;
    }

    /**
     * Fraction of replacement color blended into each affected pixel [0, 1].
     *
     * @return minimum, preferred and maximum blend fractions
     */
    public DoubleRange blendStrength() {
        return BLEND_STRENGTH;
    }

    /**
     * Equal preference for allowing or disallowing solid-color blocks.
     * Allowing them permits the effect to select a palette color for some blocks;
     * it does not guarantee that every affected block will use one.
     *
     * @return equal random probability for either setting
     */
    public BooleanPreference allowColorBlocks() {
        return COLOR_BLOCK_PREFERENCE;
    }

    /**
     * Supplies the exact preferred-mode setting independently of random-selection probability.
     * @return false; solid-color blocks are disabled unless selected manually or randomly
     */
    public boolean defaultAllowColorBlocks() {
        return DEFAULT_ALLOW_COLOR_BLOCKS;
    }
}
