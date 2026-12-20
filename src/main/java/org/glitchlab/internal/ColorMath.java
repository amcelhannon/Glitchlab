package org.glitchlab.internal;

// Java packed ARGB layout: ColorModel.getRGBdefault(); see ARGB.
import static org.glitchlab.internal.ARGB.MAX_CHANNEL_VALUE;

/**
 * Shared calculations for measuring luma, comparing colors, and reconstructing color
 * at a requested luma, subject to RGB rounding.
 *
 * Luma is an estimate of perceived brightness calculated from encoded red, green
 * and blue values using ITU-R BT.601 weights. It is not physical light intensity
 * (luminance) or the brightness component of HSB.
 *
 * All three luma methods use the same exact integer-weighted RGB sum.
 * Use the sum to compare luma, calculateLuma for luma on the RGB channel
 * scale, or calculateNormalizedLuma for luma as a fraction of white.
 * Only the division into the requested luma scale introduces floating-point rounding.
 */
public final class ColorMath {
    // ITU-R BT.601: https://www.itu.int/rec/R-REC-BT.601
    // Conversion equations: https://registry.khronos.org/DataFormat/specs/1.4/dataformat.1.4.inline.html
    // The standard luma fractions 0.299, 0.587 and 0.114 expressed as integer weights.
    /** Red numerator of the BT.601 luma weighting, scaled by 1000. */
    private static final int RED_LUMA_WEIGHT = 299;
    /** Green numerator of the BT.601 luma weighting, scaled by 1000. */
    private static final int GREEN_LUMA_WEIGHT = 587;
    /** Blue numerator of the BT.601 integer luma weighting. */
    private static final int BLUE_LUMA_WEIGHT = 114;
    /** Sum of the three integer luma weights, used to normalize their weighted sum. */
    private static final int LUMA_WEIGHT_TOTAL = RED_LUMA_WEIGHT + GREEN_LUMA_WEIGHT + BLUE_LUMA_WEIGHT;
    /** BT.601 contribution of red to encoded luma. */
    public static final double RED_LUMA_FRACTION = RED_LUMA_WEIGHT / (double) LUMA_WEIGHT_TOTAL;
    /** BT.601 contribution of green to encoded luma. */
    public static final double GREEN_LUMA_FRACTION = GREEN_LUMA_WEIGHT / (double) LUMA_WEIGHT_TOTAL;
    /** BT.601 contribution of blue to encoded luma. */
    public static final double BLUE_LUMA_FRACTION = BLUE_LUMA_WEIGHT / (double) LUMA_WEIGHT_TOTAL;

    /**
     * Prevents creation of instances of this utility class.
     * See the developer guide, "Shared resources and effect contracts — ColorMath".
     */
    private ColorMath() {}

    /**
     * Calculates BT.601 encoded luma on the RGB channel scale.
     * See the developer guide, "Shared resources and effect contracts — ColorMath".
     * @param pixel packed ARGB pixel; opacity is ignored
     * @return luma between 0 (black) and 255 (white), including fractional values
     */
    public static double calculateLuma(int pixel) {
        // Divide the exact weighted sum by the total weight to return to the RGB scale.
        return calculateIntegerLumaSum(pixel) / (double) LUMA_WEIGHT_TOTAL;
    }

    /**
     * Calculates the exact BT.601 integer-weighted RGB sum before division by the weight total.
     * All luma calculations start with this sum. Pixel Sort also uses it directly
     * to compare luma without splitting ties through floating-point rounding.
     * See the developer guide, "Shared resources and effect contracts — ColorMath".
     * @param pixel packed ARGB pixel; opacity is ignored
     * @return integer luma sum, from zero to the maximum channel value times the total of the weights
     */
    public static int calculateIntegerLumaSum(int pixel) {
        int red = ARGB.getRed(pixel);
        int green = ARGB.getGreen(pixel);
        int blue = ARGB.getBlue(pixel);
        // BT.601 weights expressed as integers preserve exact comparison ties.
        // Green has the greatest weight and blue the least because the channels
        // contribute differently to perceived brightness. The maximum sum is
        // 255 times the total weight, which fits comfortably in an int.
        return RED_LUMA_WEIGHT * red + GREEN_LUMA_WEIGHT * green + BLUE_LUMA_WEIGHT * blue;
    }

    /**
     * Calculates BT.601 encoded luma as a fraction of the maximum possible luma.
     * Pixel Sort uses this fraction to decide whether a pixel falls within the
     * requested luma range.
     * See the developer guide, "Shared resources and effect contracts — ColorMath".
     * @param pixel packed ARGB pixel; opacity is ignored
     * @return luma between 0 (black) and 1 (white)
     */
    public static double calculateNormalizedLuma(int pixel) {
        // Divide by the weighted sum for white so black maps to zero and white to one.
        // Dividing once also avoids an extra floating-point rounding step.
        return calculateIntegerLumaSum(pixel) / (double) (MAX_CHANNEL_VALUE * LUMA_WEIGHT_TOTAL);
    }

    /**
     * Calculates new red, green and blue values at the requested luma.
     * Red and blue differences describe how far those channels should be above or
     * below luma. Green is calculated so the weighted luma equals the requested value.
     * Reduces all three differences together if any channel would leave its valid range.
     * See the developer guide, "Shared resources and effect contracts — ColorMath".
     * @param original packed ARGB pixel supplying the original opacity
     * @param luma requested encoded luma in [0, 255], allowing floating-point rounding at the boundaries
     * @param redDifference requested red value minus luma, finite
     * @param blueDifference requested blue value minus luma, finite
     * @return packed ARGB pixel retaining original opacity and requested luma up to RGB rounding
     */
    public static int reconstructPixelAtLuma(int original, double luma, double redDifference,
                                              double blueDifference) {
        return reconstructPixelAtLuma(original, luma, redDifference,
                calculateGreenDifference(redDifference, blueDifference), blueDifference);
    }

    /**
     * Reconstructs RGB using all three supplied channel differences. This preserves
     * the caller's arithmetic: an original green-minus-luma difference need not be
     * recomputed from red and blue. A common non-amplifying multiplier fits the gamut.
     * See the developer guide, "Shared resources and effect contracts — ColorMath".
     * @param original packed ARGB pixel supplying opacity
     * @param luma requested encoded luma in [0, 255], allowing boundary rounding
     * @param redDifference red minus luma, finite
     * @param greenDifference green minus luma, finite
     * @param blueDifference blue minus luma, finite
     * @return packed ARGB with original alpha; luma is preserved up to rounding
     *         when the supplied differences have a zero BT.601 weighted sum
     */
    public static int reconstructPixelAtLuma(int original, double luma, double redDifference,
                                              double greenDifference, double blueDifference) {
        double colorMultiplier = calculateGamutMultiplier(luma, redDifference, greenDifference, blueDifference);
        int red = roundToChannelValue(luma + colorMultiplier * redDifference);
        int green = roundToChannelValue(luma + colorMultiplier * greenDifference);
        int blue = roundToChannelValue(luma + colorMultiplier * blueDifference);
        return ARGB.replaceRGB(original, ARGB.packRGB(red, green, blue));
    }

    /**
     * Solves the BT.601 weighted sum of channel differences equal to zero for green.
     * See the developer guide, "Shared resources and effect contracts — ColorMath".
     * @param redDifference finite red minus encoded luma
     * @param blueDifference finite blue minus encoded luma
     * @return green minus luma, subject to floating-point rounding
     */
    public static double calculateGreenDifference(double redDifference, double blueDifference) {
        return -(RED_LUMA_FRACTION * redDifference + BLUE_LUMA_FRACTION * blueDifference)
                / GREEN_LUMA_FRACTION;
    }

    /**
     * Finds the common multiplier that fits all three channel differences in gamut
     * without amplifying any difference. The tightest channel boundary determines it.
     * See the developer guide, "Shared resources and effect contracts — ColorMath".
     * @param luma encoded luma in [0, 255], allowing boundary rounding
     * @param redDifference finite red minus luma
     * @param greenDifference finite green minus luma
     * @param blueDifference finite blue minus luma
     * @return common multiplier, in [0, 1] for in-range luma and finite differences
     */
    private static double calculateGamutMultiplier(double luma, double redDifference,
                                                     double greenDifference, double blueDifference) {
        double maximumRedMultiplier = calculateMaximumColorMultiplier(luma, redDifference);
        double maximumGreenMultiplier = calculateMaximumColorMultiplier(luma, greenDifference);
        double maximumBlueMultiplier = calculateMaximumColorMultiplier(luma, blueDifference);
        return Math.min(1, Math.min(maximumRedMultiplier,
                Math.min(maximumGreenMultiplier, maximumBlueMultiplier)));
    }

    /**
     * Finds how many times a requested channel difference can be added to luma
     * before the channel reaches black (0) or its maximum value (255).
     * This is an uncapped limit, not necessarily a fraction between zero and one.
     * A zero difference does not need limiting; one is returned by convention.
     * See the developer guide, "Shared resources and effect contracts — ColorMath".
     * @param luma encoded luma in [0, 255], allowing floating-point rounding at the boundaries
     * @param difference requested channel value minus luma, finite
     * @return maximum multiplier before reaching a channel boundary (possibly greater than one);
     *         one if the difference is zero
     */
    private static double calculateMaximumColorMultiplier(double luma, double difference) {
        // Each channel equals luma + multiplier * difference. Solve for the
        // multiplier at the upper boundary for positive differences, or zero for negative ones.
        if (difference > 0) {
            return (MAX_CHANNEL_VALUE - luma) / difference;
        }
        if (difference < 0) {
            return -luma / difference;
        }
        return 1;
    }

    /**
     * Rounds a calculated color to the nearest valid whole-number RGB channel value.
     * Rounding before clipping gives the same answer as clipping before rounding
     * because both bounds are integers and rounding is monotonic. Keep the rounded
     * value as a long until it is bounded to avoid integer overflow for large inputs.
     * See the developer guide, "Shared resources and effect contracts — ColorMath".
     * @param value calculated channel value; normally finite, with out-of-range values clipped
     *              (Java Math.round maps NaN to zero and infinities to long endpoints)
     * @return rounded value limited to the Java ARGB channel range [0, 255]
     */
    public static int roundToChannelValue(double value) {
        return Math.clamp(Math.round(value), 0, MAX_CHANNEL_VALUE);
    }

    /**
     * Blends encoded RGB channels toward a replacement color, retaining original alpha.
     * This is not linear-light or opacity-weighted interpolation; hidden RGB is blended
     * even when the original alpha is zero. Valid channel endpoints and a normalized
     * strength keep the result in range; each channel is rounded once.
     * See the developer guide, "Shared resources and effect contracts — ColorMath".
     * @param original packed ARGB pixel
     * @param replacement packed RGB color; any alpha bits are ignored
     * @param strength finite replacement fraction in [0, 1], validated by caller
     * @return packed pixel with blended RGB and original alpha
     */
    public static int blendRGBPreservingAlpha(int original, int replacement, double strength) {
        if (strength == 1) {
            return ARGB.replaceRGB(original, replacement & ~ARGB.ALPHA_MASK);
        }
        int red = (int) Math.round(InterpolationMath.interpolateLinearly(
                ARGB.getRed(original), ARGB.getRed(replacement), strength));
        int green = (int) Math.round(InterpolationMath.interpolateLinearly(
                ARGB.getGreen(original), ARGB.getGreen(replacement), strength));
        int blue = (int) Math.round(InterpolationMath.interpolateLinearly(
                ARGB.getBlue(original), ARGB.getBlue(replacement), strength));
        return ARGB.replaceRGB(original, ARGB.packRGB(red, green, blue));
    }
}
