package org.glitchlab.effects;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.internal.ARGB;
import org.glitchlab.internal.ColorMath;
import org.glitchlab.internal.ImageSupport;
import org.glitchlab.internal.ParameterValidation;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.thresholds.NoiseThresholds;
import org.glitchlab.internal.PixelCoordinates;
import org.glitchlab.internal.ProceduralRandom;

import java.awt.image.BufferedImage;
import java.util.Objects;

// Java packed ARGB layout: ColorModel.getRGBdefault(); see ARGB and the README mathematical attributions.
import static org.glitchlab.internal.ARGB.MAX_CHANNEL_VALUE;

/**
 * Creates noise in roughly square blocks by replacing their colors with a shifted
 * average color or, occasionally, a solid color. Blocks stay in place during video;
 * their brightness changes over time.
 */
public final class NoiseEffect implements FrameEffect<NoiseEffect.Parameters> {
    /** Creates a stateless noise renderer. */
    public NoiseEffect() {}


    // Packed RGB occupies only the lowest 24 bits (see ARGB.packRGB), so -1 cannot be a color.
    /** Sentinel indicating that a solid palette color was not selected. */
    private static final int NO_REPLACEMENT_COLOR = -1;

    // Project-specific palette and per-activated-block probability of using a solid color.
    // The original reason for the exact probability and palette selection is undocumented.
    /** Conditional probability of solid-color replacement when allowed. */
    private static final double COLOR_BLOCK_PROBABILITY = 0.0025;
    /** Existing ordered palette used by solid-color replacement. */
    private static final int[] REPLACEMENT_COLORS = {
            0xff0000, // Red
            0x00ff00, // Green
            0x0000ff, // Blue
            0x00ffff, // Cyan
            0xff00ff, // Magenta
            0xffff00, // Yellow
            0x000000, // Black
            0xffc800, // Orange
            0x808080, // Gray
            0xc0c0c0  // Light gray
    };

    // Generate new brightness values at this frequency and smoothly blend between them.
    // Give the fixed random value more weight so each block retains its brightness bias.
    // The original reasons for the exact frequency and weights are undocumented.
    /** Rate of the changing brightness control samples. */
    private static final double BRIGHTNESS_FREQUENCY_HZ = 6;
    /** Contribution of fixed brightness to the combined adjustment. */
    private static final double PERSISTENT_BRIGHTNESS_WEIGHT = 0.65;
    /** Contribution of changing brightness to the combined adjustment. */
    private static final double CHANGING_BRIGHTNESS_WEIGHT = 0.35;

    // ProceduralRandom uses a separate identifier for each random property of a block.
    // Keep these identifiers unchanged so saved seeds reproduce the same noise.
    /** Seeded address for block selection. */
    private static final int ACTIVATION_RANDOM_ID = 0;
    /** Seeded address for choosing solid-color replacement. */
    private static final int COLOR_BLOCK_RANDOM_ID = 1;
    /** Seeded address for selecting a palette color. */
    private static final int COLOR_CHOICE_RANDOM_ID = 2;
    /** Independent random property address for animated brightness. */
    private static final int CHANGING_BRIGHTNESS_RANDOM_ID = 3;
    /** Independent random property address for persistent block brightness. */
    private static final int PERSISTENT_BRIGHTNESS_RANDOM_ID = 4;

    /**
     * Applies random block noise while retaining each pixel's opacity.
     *
     * See the developer guide, "Ordinary effects — NoiseEffect".
     * @param input image to process; must not be modified during the call
     * @param parameters settings for this effect
     * @param context EffectContext record [random seed, elapsed time]
     * @return a new ARGB image of the same dimensions
     * @throws NullPointerException if any argument is null
     */
    @Override
    public BufferedImage apply(BufferedImage input, Parameters parameters, EffectContext context) {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(context, "context");

        BufferedImage output = ImageSupport.createARGBCopy(input);
        if (parameters.blockActivationProbability() == 0 || parameters.blendStrength() == 0) {
            return output;
        }

        applyNoiseBlocks(output, parameters, context);
        return output;
    }

    /**
     * Visits each block from left to right, top to bottom, and modifies selected blocks.
     * The same height-derived block size is used for both axes to keep blocks roughly square.
     *
     * See the developer guide, "Ordinary effects — NoiseEffect".
     * @param output writable ARGB copy of the input image, modified in place
     * @param parameters validated noise settings
     * @param context EffectContext record [random seed, elapsed time]
     */
    private static void applyNoiseBlocks(BufferedImage output, Parameters parameters, EffectContext context) {
        int width = output.getWidth();
        int height = output.getHeight();
        int blockRows = Math.min(height, parameters.blockRowCount());
        double blendStrength = parameters.blendStrength();
        int[] pixels = ImageSupport.getWritableARGBPixels(output);

        for (int y = 0, blockRow = 0; y < height; blockRow++) {
            int endY = calculateBlockBoundaryInPixels(blockRow + 1L, height, height, blockRows);

            for (int x = 0, blockColumn = 0; x < width; blockColumn++) {
                int endX = calculateBlockBoundaryInPixels(blockColumn + 1L, width, height, blockRows);
                // Give each block a unique ID using its row and column. Packing both
                // into a long keeps the same ID regardless of the number of columns.
                long blockId = PixelCoordinates.packCoordinates(blockColumn, blockRow);

                // Select blocks using a fixed random value (Stafford's Mix13 via ProceduralRandom).
                // Increasing the probability adds blocks without changing those already selected.
                if (ProceduralRandom.stableRandom(context.seed(), blockId, ACTIVATION_RANDOM_ID)
                        < parameters.blockActivationProbability()) {
                    int replacement = calculateReplacementColor(pixels, width, x, y, endX, endY,
                            parameters, context, blockId);
                    if (replacement != NO_REPLACEMENT_COLOR) {
                        blendBlock(pixels, width, x, y, endX, endY, replacement, blendStrength);
                    }
                }

                x = endX;
            }

            y = endY;
        }
    }

    /**
     * Calculates a block boundary in pixels, clipped to the image edge.
     * Divide the image height by the number of block rows to obtain the ideal square side length.
     * Multiply by the boundary index before rounding down so fractional lengths do not
     * accumulate a rounding error across successive blocks.
     *
     * See the developer guide, "Ordinary effects — NoiseEffect".
     * @param index number of block widths or heights from the origin
     * @param limit image dimension along the requested axis in pixels
     * @param height full image height in pixels
     * @param blockRows positive number of block rows
     * @return pixel coordinate of the boundary
     */
    private static int calculateBlockBoundaryInPixels(long index, int limit, int height, int blockRows) {
        return (int) Math.min(limit, index * height / blockRows);
    }

    /**
     * Chooses a solid palette color or a brightness-adjusted average for a nonempty block.
     *
     * See the developer guide, "Ordinary effects — NoiseEffect".
     * @param pixels packed ARGB image pixels in row order
     * @param width image width in pixels
     * @param x first block column in pixels
     * @param y first block row in pixels
     * @param endX exclusive right boundary in pixels
     * @param endY exclusive bottom boundary in pixels
     * @param parameters noise settings
     * @param context EffectContext record [random seed, elapsed time]
     * @param blockId repeatable identifier for this block
     * @return packed RGB replacement color, without alpha, or NO_REPLACEMENT_COLOR
     *         if the average-color branch has no visible pixels
     */
    private static int calculateReplacementColor(int[] pixels, int width, int x, int y, int endX, int endY,
                                                 Parameters parameters, EffectContext context, long blockId) {
        // Stable randomness keeps the same colored blocks and colors throughout an effect.
        // Uses ProceduralRandom (Stafford's Mix13; see its source for attribution).
        if (parameters.allowColorBlocks() && ProceduralRandom.stableRandom(context.seed(), blockId,
                COLOR_BLOCK_RANDOM_ID) < COLOR_BLOCK_PROBABILITY) {
            int colorIndex = (int) (ProceduralRandom.stableRandom(context.seed(), blockId,
                    COLOR_CHOICE_RANDOM_ID) * REPLACEMENT_COLORS.length);
            return REPLACEMENT_COLORS[colorIndex];
        }

        int brightnessChange = sampleBrightnessChange(context, blockId, parameters.maxBrightnessChange());
        return calculateOpacityWeightedColor(pixels, width, x, y, endX, endY, brightnessChange);
    }

    /**
     * Calculates a signed brightness adjustment within the requested fraction of the RGB range,
     * rounded to the nearest whole channel unit.
     * A fixed random value gives each block a consistent tendency to darken or brighten;
     * a second, smoothly changing value makes that tendency fluctuate over time.
     *
     * See the developer guide, "Ordinary effects — NoiseEffect".
     * @param context EffectContext record [random seed, elapsed time]
     * @param blockId repeatable identifier for this block
     * @param maxBrightnessChange maximum additive adjustment to the average color, as a fraction of the RGB channel range [0, 1]
     * @return signed additive change to each average RGB channel, in units of its 0–255 range;
     *         negative values darken the average, positive values brighten it
     */
    private static int sampleBrightnessChange(EffectContext context, long blockId, double maxBrightnessChange) {
        // Convert the requested maximum fraction to the 0–255 RGB range.
        double maxChannelChange = maxBrightnessChange * MAX_CHANNEL_VALUE;

        // Uses ProceduralRandom's Mix13-based randomness and cubic smoothstep interpolation.
        // Signed random values allow both darkening and brightening.
        double changing = ProceduralRandom.smoothSignedRandom(context.seed(), blockId,
                CHANGING_BRIGHTNESS_RANDOM_ID, context.elapsedTimeSeconds(), BRIGHTNESS_FREQUENCY_HZ);
        double persistent = ProceduralRandom.stableSignedRandom(context.seed(), blockId,
                PERSISTENT_BRIGHTNESS_RANDOM_ID);

        double change = PERSISTENT_BRIGHTNESS_WEIGHT * persistent + CHANGING_BRIGHTNESS_WEIGHT * changing;

        // Round only after combining the two random values and applying the requested limit.
        return (int) Math.round(change * maxChannelChange);
    }

    /**
     * Calculates a block's average RGB color, giving more visible pixels greater influence,
     * then adjusts its brightness. The average uses encoded RGB values, not linear-light values.
     *
     * See the developer guide, "Ordinary effects — NoiseEffect".
     * @param pixels packed ARGB image pixels in row order
     * @param width image width in pixels
     * @param x first block column in pixels
     * @param y first block row in pixels
     * @param endX exclusive right boundary in pixels
     * @param endY exclusive bottom boundary in pixels
     * @param brightnessChange signed change in RGB channel units
     * @return packed RGB color with each channel limited to [0, 255], without alpha,
     *         or NO_REPLACEMENT_COLOR if every pixel is fully transparent
     */
    private static int calculateOpacityWeightedColor(int[] pixels, int width, int x, int y, int endX, int endY,
                                                      int brightnessChange) {
        long weightedRed = 0;
        long weightedGreen = 0;
        long weightedBlue = 0;
        long totalOpacity = 0;

        // Multiply each channel by the pixel's opacity, then divide by the sum of opacities.
        // Invisible pixels contribute nothing; partially transparent pixels contribute less.
        // Integer alpha values can be used directly because the common factor 1/255 cancels.
        // Use long totals to avoid overflow when averaging large blocks.
        for (int row = y; row < endY; row++) {
            for (int i = row * width + x; i < row * width + endX; i++) {
                int pixel = pixels[i];
                int opacity = ARGB.getAlpha(pixel);
                weightedRed += ARGB.getRed(pixel) * opacity;
                weightedGreen += ARGB.getGreen(pixel) * opacity;
                weightedBlue += ARGB.getBlue(pixel) * opacity;
                totalOpacity += opacity;
            }
        }

        // There is no visible color to average. Leave the block's original pixels untouched.
        if (totalOpacity == 0) {
            return NO_REPLACEMENT_COLOR;
        }

        // Round each average down by integer division, then add the same signed adjustment
        // to all three channels. Clamp to the valid RGB range because addition can exceed it.
        int shiftedRed = Math.clamp((int) (weightedRed / totalOpacity) + brightnessChange, 0, MAX_CHANNEL_VALUE);
        int shiftedGreen = Math.clamp((int) (weightedGreen / totalOpacity) + brightnessChange, 0, MAX_CHANNEL_VALUE);
        int shiftedBlue = Math.clamp((int) (weightedBlue / totalOpacity) + brightnessChange, 0, MAX_CHANNEL_VALUE);

        return ARGB.packRGB(shiftedRed, shiftedGreen, shiftedBlue);
    }

    /**
     * Modifies the pixels of a block by blending in the replacement color, retaining opacity.
     *
     * See the developer guide, "Ordinary effects — NoiseEffect".
     * @param pixels packed ARGB image pixels in row order
     * @param width image width in pixels
     * @param x first block column in pixels
     * @param y first block row in pixels
     * @param endX exclusive right boundary in pixels
     * @param endY exclusive bottom boundary in pixels
     * @param replacement packed RGB replacement color, without alpha
     * @param strength fraction of replacement color to apply [0, 1]
     */
    private static void blendBlock(int[] pixels, int width, int x, int y, int endX, int endY,
                                   int replacement, double strength) {
        for (int row = y; row < endY; row++) {
            for (int i = row * width + x; i < row * width + endX; i++) {
                pixels[i] = ColorMath.blendRGBPreservingAlpha(pixels[i], replacement, strength);
            }
        }
    }

    /**
     * Settings for one noise effect. These are technical limits, not artistic thresholds.
     *
     * @param blockRowCount requested number of block rows across the image height,
     *                      capped at the image height in pixels
     * @param blockActivationProbability probability of affecting each block [0, 1]
     * @param maxBrightnessChange maximum additive adjustment to the average color, expressed
     *                            as a fraction of the RGB channel range [0, 1]; this does not limit
     *                            the total change to each original pixel, since averaging and
     *                            solid-color replacement can still change it when the adjustment is zero
     * @param allowColorBlocks whether selected blocks may occasionally use a solid palette color
     *                         instead of their brightness-adjusted average color
     * @param blendStrength fraction of the replacement color to blend into each pixel (0 to 1)
     */
    public record Parameters(
            @ParameterInfo(description = "Number of block rows; rendering caps this at image height.",
                    unit = "rows",
                    minimum = ParameterValidation.MINIMUM_POSITIVE_COUNT, maximum = Integer.MAX_VALUE,
                    thresholds = NoiseThresholds.class,
                    artisticRange = "blockRowCount")
            int blockRowCount,
            @ParameterInfo(description = "Chance of affecting a block.",
                    unit = "probability",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = NoiseThresholds.class,
                    artisticRange = "blockActivationProbability")
            double blockActivationProbability,
            @ParameterInfo(description = "Maximum additive change to average block color.",
                    unit = "fraction of RGB channel range",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = NoiseThresholds.class,
                    artisticRange = "maxBrightnessChange")
            double maxBrightnessChange,
            @ParameterInfo(description = "Permit solid palette colors in affected blocks.")
            boolean allowColorBlocks,
            @ParameterInfo(description = "Amount of replacement color blended into each pixel.",
                    unit = "fraction",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = NoiseThresholds.class,
                    artisticRange = "blendStrength")
            double blendStrength) {
        /**
         * Creates validated noise settings.
         *
         * See the developer guide, "Ordinary effects — NoiseEffect".
         * @param blockRowCount positive number of block rows, capped at image height during rendering
         * @param blockActivationProbability probability of affecting each block [0, 1]
         * @param maxBrightnessChange maximum additive adjustment to the average color, as a fraction of the RGB channel range [0, 1]
         * @param allowColorBlocks whether solid palette colors are permitted
         * @param blendStrength fraction of replacement color to blend into each pixel [0, 1]
         * @throws IllegalArgumentException if the row count is not positive or a fraction is outside the finite range [0, 1]
         */
        public Parameters {
            ParameterValidation.validateNormalizedValue(blockActivationProbability, "blockActivationProbability");
            ParameterValidation.validateNormalizedValue(maxBrightnessChange, "maxBrightnessChange");
            ParameterValidation.validateNormalizedValue(blendStrength, "blendStrength");

            if (blockRowCount < ParameterValidation.MINIMUM_POSITIVE_COUNT) {
                throw new IllegalArgumentException("Noise block row count must be positive");
            }
        }

    }
}
