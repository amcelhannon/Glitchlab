package org.glitchlab.effects;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.thresholds.RGBSplitThresholds;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.internal.ARGB;
import org.glitchlab.internal.ImageSupport;
import org.glitchlab.internal.ParameterValidation;
import org.glitchlab.internal.PixelInterpolation;
import org.glitchlab.internal.ProceduralRandom;

import java.awt.image.BufferedImage;
import java.util.Objects;

// Java packed ARGB layout: ColorModel.getRGBdefault(); see ARGB and the README mathematical attributions.
import static org.glitchlab.internal.ARGB.BLUE_SHIFT;
import static org.glitchlab.internal.ARGB.RED_SHIFT;

/**
 * Moves the red and blue parts of an image in opposite directions.
 * Green and transparency stay where they were. The separation creates colored
 * outlines around objects without moving the objects themselves.
 */
public final class RGBSplitEffect implements FrameEffect<RGBSplitEffect.Parameters> {
    /** Creates a stateless RGB split renderer. */
    public RGBSplitEffect() {}

    // Existing artistic choices: three random control values per second and a
    // minimum displacement of 80% of the requested maximum. Their exact original
    // selection rationale is undocumented; retain them for the approved motion.
    /** Rate of random displacement control samples, not the output frame rate. */
    private static final double SHIFT_VARIATION_HZ = 3.0;
    /** Lower bound of the seeded displacement multiplier. */
    private static final double MINIMUM_SHIFT_MULTIPLIER = 0.8;

    /** Inclusive lower endpoint of the direction angle. */
    private static final int MINIMUM_DIRECTION_DEGREES = 0;
    /** Period of the displacement direction, in degrees. */
    private static final int DEGREES_PER_FULL_TURN = 360;

    // Remove tiny sine/cosine rounding errors at the horizontal and vertical axes.
    // Retain the existing tolerance; its exact selection rationale is undocumented.
    /** Suppresses residual trigonometric rounding error at the cardinal axes. */
    private static final double DIRECTION_ZERO_TOLERANCE = 1e-12;

    // This effect randomizes one object (the image) and one property (displacement).
    /** Seeded feature address of the single whole-image displacement. */
    private static final long IMAGE_FEATURE_ID = 0;
    /** Seeded property address of the varying displacement magnitude. */
    private static final long SHIFT_PROPERTY_ID = 0;

    /**
     * Moves red and blue in opposite directions while retaining green and opacity.
     *
     * See the developer guide, "Ordinary effects — RGBSplitEffect".
     * @param input image to process; must not be modified during the call
     * @param parameters settings for this effect
     * @param context EffectContext record [random seed, elapsed time]
     * @return a new ARGB image of the same dimensions
     * @throws NullPointerException if any argument is null
     * @throws IllegalArgumentException if a nonzero shift is requested and elapsed time
     *         exceeds the random generator's precision limit
     */
    @Override
    public BufferedImage apply(BufferedImage input, Parameters parameters, EffectContext context) {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(context, "context");

        BufferedImage output = ImageSupport.createARGBCopy(input);

        if (parameters.shiftFraction() == 0) {
            return output;
        }

        int width = output.getWidth();
        int height = output.getHeight();

        // Sine and cosine split the displacement into horizontal and vertical fractions.
        // Multiply each fraction by its corresponding image dimension to get pixels.
        // Image coordinates increase to the right and down, so 90 degrees is down.
        double angleRadians = Math.toRadians(parameters.directionDegrees() % DEGREES_PER_FULL_TURN);
        double shiftFraction = calculateActualShiftFraction(parameters, context);
        double shiftX = shiftFraction * width * zeroNearZeroComponent(StrictMath.cos(angleRadians));
        double shiftY = shiftFraction * height * zeroNearZeroComponent(StrictMath.sin(angleRadians));

        int[] destination = ImageSupport.getWritableARGBPixels(output);
        splitColorChannels(destination, width, height, shiftX, shiftY);
        return output;
    }

    /**
     * Moves the red and blue channels in opposite directions, without changing
     * the green channel or opacity of the destination pixels.
     *
     * See the developer guide, "Ordinary effects — RGBSplitEffect".
     * @param destination writable, tightly packed ARGB pixels; modified in place
     * @param width image width in pixels
     * @param height image height in pixels
     * @param shiftX horizontal displacement of red in pixels (positive moves right)
     * @param shiftY vertical displacement of red in pixels (positive moves down)
     */
    private static void splitColorChannels(int[] destination, int width, int height,
                                           double shiftX, double shiftY) {
        // Always read the original colors, not pixels already changed by the effect.
        int[] source = destination.clone();

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int index = y * width + x;
                int original = source[index];

                // Fully transparent pixels cannot show the effect. Leave them alone.
                if (ARGB.getAlpha(original) == 0) {
                    continue;
                }

                // Read from the opposite direction of movement to fill every output pixel.
                // For fractional positions, each neighboring pixel contributes its horizontal
                // weight times its vertical weight times its opacity. PixelInterpolation divides
                // the weighted color sum by the total weight so invisible colors do not bleed in.
                // Only the requested color channel is sampled; the output opacity stays fixed.
                int red = PixelInterpolation.interpolateChannel(source, width, height,
                        x - shiftX, y - shiftY, original, RED_SHIFT);

                int blue = PixelInterpolation.interpolateChannel(source, width, height,
                        x + shiftX, y + shiftY, original, BLUE_SHIFT);

                destination[index] = ARGB.replaceRedAndBlue(original, red, blue);
            }
        }
    }

    /**
     * Calculates the actual displacement fraction within the requested maximum.
     * A smooth random value selects a multiplier between the minimum shift
     * multiplier and one, varying the separation over time without changing direction.
     *
     * See the developer guide, "Ordinary effects — RGBSplitEffect".
     * @param parameters settings containing the requested maximum displacement fraction
     * @param context EffectContext record [random seed, elapsed time]
     * @return actual displacement as a fraction of the corresponding image dimension
     * @throws IllegalArgumentException if elapsed time exceeds the random generator's precision limit
     */
    private static double calculateActualShiftFraction(Parameters parameters, EffectContext context) {
        double variation = ProceduralRandom.smoothRandom(
                context.seed(), IMAGE_FEATURE_ID, SHIFT_PROPERTY_ID, context.elapsedTimeSeconds(), SHIFT_VARIATION_HZ);

        return parameters.shiftFraction()
                * (MINIMUM_SHIFT_MULTIPLIER + (1 - MINIMUM_SHIFT_MULTIPLIER) * variation);
    }

    /**
     * Removes tiny floating-point errors from a direction component so that
     * purely horizontal or vertical shifts do not move along the other axis.
     *
     * See the developer guide, "Ordinary effects — RGBSplitEffect".
     * @param value sine or cosine of the requested angle
     * @return zero for a component sufficiently close to zero; otherwise the original value
     */
    private static double zeroNearZeroComponent(double value) {
        if (Math.abs(value) < DIRECTION_ZERO_TOLERANCE) {
            return 0;
        }
        return value;
    }

    /**
     * Settings for one RGB split. These are technical limits, not artistic thresholds.
     *
     * @param shiftFraction maximum shift as a fraction of image width/height (0 to 1).
     *                      For example, 0.05 means up to 5% of the corresponding dimension.
     * @param directionDegrees direction in normalized image coordinates: 0 = right,
     *                         90 = down, 180 = left, 270 = up. On a nonsquare image,
     *                         horizontal and vertical distances use different dimensions.
     *                         Blue always moves in the opposite direction.
     */
    public record Parameters(
            @ParameterInfo(description = "Maximum red and blue displacement in opposite directions.",
                    unit = "fraction of image width or height",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = RGBSplitThresholds.class,
                    artisticRange = "shiftFraction")
            double shiftFraction,
            @ParameterInfo(description = "Direction of red displacement, clockwise from right.",
                    unit = "degrees",
                    minimum = MINIMUM_DIRECTION_DEGREES, maximum = DEGREES_PER_FULL_TURN,
                    thresholds = RGBSplitThresholds.class,
                    artisticRange = "directionDegrees")
            double directionDegrees) {
        /**
         * Creates validated RGB split settings.
         *
         * See the developer guide, "Ordinary effects — RGBSplitEffect".
         * @param shiftFraction maximum displacement as a fraction of image width or height [0, 1]
         * @param directionDegrees direction of red displacement in degrees [0, 360]
         * @throws IllegalArgumentException if either setting is outside its finite permitted range
         */
        public Parameters {
            ParameterValidation.validateNormalizedValue(shiftFraction, "shiftFraction");

            if (!Double.isFinite(directionDegrees) || directionDegrees < MINIMUM_DIRECTION_DEGREES || directionDegrees > DEGREES_PER_FULL_TURN) {
                throw new IllegalArgumentException("directionDegrees must be in [0, 360]");
            }
        }
    }
}
