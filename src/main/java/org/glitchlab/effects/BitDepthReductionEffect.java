package org.glitchlab.effects;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.thresholds.BitDepthReductionThresholds;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.internal.ARGB;
import org.glitchlab.internal.ColorMath;
import org.glitchlab.internal.ImageSupport;

import java.awt.image.BufferedImage;
import java.util.Objects;

// Java packed ARGB layout: ColorModel.getRGBdefault(); see ARGB.
import static org.glitchlab.internal.ARGB.BITS_PER_CHANNEL;
import static org.glitchlab.internal.ARGB.MAX_CHANNEL_VALUE;

/**
 * Limits the image to fewer shades of color (RGB mode) or brightness (LUMA mode).
 * Each RGB component or luma value is rounded to an allowed shade. Optional ordered
 * dithering varies rounding across neighboring pixels to make abrupt shade changes less visible.
 * In LUMA mode, reconstructing and rounding RGB may slightly alter the chosen luma.
 */
public final class BitDepthReductionEffect implements FrameEffect<BitDepthReductionEffect.Parameters> {
    /** Smallest precision that retains at least two channel shades. */
    private static final int MINIMUM_BITS = 1;

    // Standard ordered-dither pattern popularized by Bryce Bayer, An Optimum Method
    // for Two-Level Rendition of Continuous-Tone Pictures (1973).
    // Exact matrix reference: https://mrob.com/pub/muency/ordereddithering.html
    // The original Glitch Lab source does not identify its immediate source.
    // Entries are threshold ranks, not RGB values. Each rank appears once per pattern.
    /** Existing Bayer threshold order; see the README mathematical attributions for its source. */
    private static final int[][] BAYER_THRESHOLD_ORDER = {
        {0, 8, 2, 10},
        {12, 4, 14, 6},
        {3, 11, 1, 9},
        {15, 7, 13, 5}
    };
    /** Width and height of the ordered dither tile. */
    private static final int DITHER_PATTERN_SIZE = BAYER_THRESHOLD_ORDER.length;
    /** Number of distinct positions in that tile. */
    private static final int DITHER_THRESHOLD_COUNT = DITHER_PATTERN_SIZE * DITHER_PATTERN_SIZE;
    /** Centers the dither offset about zero. */
    private static final double HALF_SHADE_INTERVAL = 0.5;

    /**
     * Creates an effect with no state shared between invocations.
     * See the developer guide, "Ordinary effects — BitDepthReductionEffect".
     */
    public BitDepthReductionEffect() {}

    /**
     * Reduces color or brightness precision without changing opacity or the source image.
     * The dither pattern stays fixed at the same pixel coordinates, so seed and time are unused.
     * See the developer guide, "Ordinary effects — BitDepthReductionEffect".
     * @param input image to process
     * @param parameters bit count, reduction mode and dithering choice
     * @param context EffectContext record [random seed, elapsed time]; neither is used here
     * @return independent ARGB image with reduced precision, or an exact copy at full precision
     * @throws NullPointerException if any argument is null
     */
    @Override
    public BufferedImage apply(BufferedImage input, Parameters parameters, EffectContext context) {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(context, "context");
        BufferedImage output = ImageSupport.createARGBCopy(input);

        if (parameters.bitsPerComponent() == BITS_PER_CHANNEL) {
            return output;
        }

        // Each retained bit doubles the number of available values. Shifting the binary
        // value 1 left by the bit count computes 2 raised to that count.
        // Shades include both endpoints of the channel or luma scale, so there is
        // one fewer interval than shade. RGB mode applies this scale to each channel independently.
        int numberOfShades = 1 << parameters.bitsPerComponent();
        int numberOfShadeIntervals = numberOfShades - 1;
        reduceImagePrecision(output, parameters, numberOfShadeIntervals);
        return output;
    }

    /**
     * Replaces visible pixels in the owned output image with reduced-precision pixels.
     * See the developer guide, "Ordinary effects — BitDepthReductionEffect".
     * @param output independently owned standard ARGB image, modified in place
     * @param parameters reduction mode and dithering choice
     * @param numberOfShadeIntervals number of gaps between allowed shades, greater than zero
     */
    private static void reduceImagePrecision(BufferedImage output, Parameters parameters, int numberOfShadeIntervals) {
        int[] pixels = ImageSupport.getWritableARGBPixels(output);
        int width = output.getWidth();
        int height = output.getHeight();

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int index = y * width + x;
                int pixel = pixels[index];
                if (ARGB.getAlpha(pixel) == 0) {
                    continue;
                }

                double roundingOffset = 0;
                if (parameters.dither()) {
                    // Bayer ordered dithering: use the fixed threshold at this pixel's position.
                    roundingOffset = calculateDitherOffset(x, y);
                }

                if (parameters.mode() == Mode.RGB) {
                    pixels[index] = reduceRGBPrecision(pixel, numberOfShadeIntervals, roundingOffset);
                } else {
                    pixels[index] = reduceLumaPrecision(pixel, numberOfShadeIntervals, roundingOffset);
                }
            }
        }
    }

    /**
     * Returns the adjustment to rounding for a pixel using the repeating Bayer pattern.
     * See the developer guide, "Ordinary effects — BitDepthReductionEffect".
     * @param x nonnegative horizontal pixel coordinate
     * @param y nonnegative vertical pixel coordinate
     * @return rounding adjustment measured in shade intervals, strictly between -0.5 and 0.5
     */
    private static double calculateDitherOffset(int x, int y) {
        // Modulo maps image coordinates to a position within the repeating Bayer pattern.
        // The rank at that position determines which direction shade rounding is biased.
        int thresholdRank = BAYER_THRESHOLD_ORDER[y % DITHER_PATTERN_SIZE][x % DITHER_PATTERN_SIZE];

        // Divide the rank midpoint by the number of ranks, then subtract half to center
        // the offsets around zero. Negative offsets favor darker shades; positive ones favor lighter shades.
        return (thresholdRank + HALF_SHADE_INTERVAL) / DITHER_THRESHOLD_COUNT - HALF_SHADE_INTERVAL;
    }

    /**
     * Rounds each RGB channel independently to an available shade.
     * See the developer guide, "Ordinary effects — BitDepthReductionEffect".
     * @param pixel original packed ARGB pixel
     * @param numberOfShadeIntervals number of gaps between allowed shades
     * @param roundingOffset adjustment to shade rounding; zero without dithering
     * @return packed ARGB pixel with original opacity and reduced RGB precision
     */
    private static int reduceRGBPrecision(int pixel, int numberOfShadeIntervals, double roundingOffset) {
        int red = roundToAvailableShade(ARGB.getRed(pixel), numberOfShadeIntervals, roundingOffset);
        int green = roundToAvailableShade(ARGB.getGreen(pixel), numberOfShadeIntervals, roundingOffset);
        int blue = roundToAvailableShade(ARGB.getBlue(pixel), numberOfShadeIntervals, roundingOffset);
        return ARGB.replaceRGB(pixel, ARGB.packRGB(red, green, blue));
    }

    /**
     * Rounds the pixel's encoded brightness to an available shade while retaining its color where possible.
     * See the developer guide, "Ordinary effects — BitDepthReductionEffect".
     * @param pixel original packed ARGB pixel
     * @param numberOfShadeIntervals number of gaps between allowed shades
     * @param roundingOffset adjustment to shade rounding; zero without dithering
     * @return packed ARGB pixel with original opacity and the chosen luma up to RGB rounding
     */
    private static int reduceLumaPrecision(int pixel, int numberOfShadeIntervals, double roundingOffset) {
        int red = ARGB.getRed(pixel);
        int green = ARGB.getGreen(pixel);
        int blue = ARGB.getBlue(pixel);

        // ITU-R BT.601 encoded brightness; see the shared ColorMath implementation.
        double originalLuma = ColorMath.calculateLuma(pixel);
        int newLuma = roundToAvailableShade(originalLuma, numberOfShadeIntervals, roundingOffset);

        // Subtracting luma leaves each channel's difference from brightness.
        // Adding these differences to the new brightness retains color, unless the channels exceed their limits.
        double redDifference = red - originalLuma;
        double greenDifference = green - originalLuma;
        double blueDifference = blue - originalLuma;

        return ColorMath.reconstructPixelAtLuma(pixel, newLuma, redDifference, greenDifference, blueDifference);
    }

    /**
     * Maps a brightness or RGB value to one of the equally spaced available shades.
     * See the developer guide, "Ordinary effects — BitDepthReductionEffect".
     * @param value original channel value or luma on the 0–255 scale
     * @param numberOfShadeIntervals number of gaps between allowed shades, greater than zero
     * @param roundingOffset adjustment to shade rounding; zero without dithering
     * @return rounded channel value corresponding to the chosen shade, including both endpoints
     */
    private static int roundToAvailableShade(double value, int numberOfShadeIntervals, double roundingOffset) {
        // Express the original value as a position along the gradient, in shade intervals.
        // Round to the nearest shade, adjusted by dithering if enabled.
        double shadePosition = value * numberOfShadeIntervals / MAX_CHANNEL_VALUE;
        long chosenShade = Math.round(shadePosition + roundingOffset);
        long boundedShade = Math.clamp(chosenShade, 0, numberOfShadeIntervals);

        // Convert the chosen shade back to the RGB channel scale and round to a whole-number value.
        return ColorMath.roundToChannelValue(boundedShade * (double) MAX_CHANNEL_VALUE / numberOfShadeIntervals);
    }

    /** Specifies whether precision is reduced in each color channel or only in encoded brightness. */
    public enum Mode {
        /** Reduce each RGB channel separately. */
        RGB,
        /** Reduce luma while preserving color differences where possible. */
        LUMA
    }

    /**
     * Settings for bit depth reduction.
     * @param bitsPerComponent number of retained bits, from one to eight; eight leaves the image unchanged
     * @param mode independent RGB reduction or luma reduction
     * @param dither whether to apply the fixed Bayer ordered-dither pattern
     */
    public record Parameters(
            @ParameterInfo(description = "Retained precision; fewer bits produce fewer shades.",
                    unit = "bits",
                    minimum = MINIMUM_BITS, maximum = BITS_PER_CHANNEL,
                    thresholds = BitDepthReductionThresholds.class,
                    artisticRange = "bitsPerComponent",
                    dependsOn = "mode")
            int bitsPerComponent,
            @ParameterInfo(description = "Reduce each RGB channel or the luma component.")
            Mode mode,
            @ParameterInfo(description = "Enable ordered dithering.")
            boolean dither) {
        /**
         * Validates the requested precision and mode.
         * See the developer guide, "Ordinary effects — BitDepthReductionEffect".
         * @param bitsPerComponent retained bit count in [1, 8]
         * @param mode reduction mode
         * @param dither whether ordered dithering is enabled
         * @throws IllegalArgumentException if the bit count is outside [1, 8]
         * @throws NullPointerException if mode is null
         */
        public Parameters {
            if (bitsPerComponent < MINIMUM_BITS || bitsPerComponent > BITS_PER_CHANNEL) {
                throw new IllegalArgumentException("bitsPerComponent must be in [1, 8]");
            }
            Objects.requireNonNull(mode, "mode");
        }
    }
}
