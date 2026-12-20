package org.glitchlab.internal;

import static org.glitchlab.internal.ARGB.BITS_PER_CHANNEL;
import static org.glitchlab.internal.ARGB.BLUE_SHIFT;
import static org.glitchlab.internal.ARGB.RED_SHIFT;
import static org.glitchlab.internal.ARGB.ALPHA_SHIFT;

/**
 * Opacity-weighted linear and bilinear pixel interpolation for fractional sampling.
 * Distance weights describe how close the requested position is to each pixel.
 * Multiplying them by opacity prevents invisible RGB from tinting visible colors.
 * Dividing the weighted color sum by total opacity recovers straight (not
 * premultiplied) RGB. Channel-only sampling preserves destination opacity at the
 * caller; whole-pixel blending also calculates new opacity. Equal-pixel shortcuts,
 * zero-opacity handling and arithmetic order are intentionally distinct.
 * For each sampled pixel i, multiply its distance weight w_i by its alpha a_i.
 * Output alpha is the sum of w_i*a_i; output RGB is the sum of w_i*a_i*c_i
 * divided by that alpha sum, separately for each color channel c.
 * The whole-pixel methods assume valid nonnegative distance weights summing to one;
 * they do not allocate temporary arrays or validate weights inside pixel loops.
 * These are standard interpolation and weighted-average formulas implemented locally;
 * see the mathematical attributions in the README and ARGB for Java's pixel representation.
 */
public final class PixelInterpolation {
    /**
     * Prevents creation of instances of this utility class.
     * See the developer guide, "Shared resources and effect contracts — PixelInterpolation".
     */
    private PixelInterpolation() {}

    /**
     * Reads one color channel at a position between pixels. A shift of 2.5 pixels,
     * for example, lands halfway between two pixel centers. Rounding the position
     * would produce visible jumps as the shift changes. Instead, blend nearby colors.
     * For a position between both rows and columns, use all four neighboring pixels
     * (bilinear interpolation).
     *
     * See the developer guide, "Shared resources and effect contracts — PixelInterpolation".
     * @param source original packed ARGB pixels in row order
     * @param width image width in pixels
     * @param height image height in pixels
     * @param x horizontal sampling position in pixels
     * @param y vertical sampling position in pixels
     * @param original fallback ARGB pixel at the output position
     * @param shift bit position of the requested color channel
     * @return interpolated channel value from 0 to 255; original channel if all weights are zero
     */
    public static int interpolateChannel(int[] source, int width, int height,
                                          double x, double y, int original, int shift) {
        long left = (long) Math.floor(x);
        long top = (long) Math.floor(y);
        double fractionX = x - left;
        double fractionY = y - top;

        int topLeft = PixelCoordinates.getPixelOrFallback(source, width, height, left, top, original);
        int topRight = PixelCoordinates.getPixelOrFallback(source, width, height, left + 1, top, original);
        int bottomLeft = PixelCoordinates.getPixelOrFallback(source, width, height, left, top + 1, original);
        int bottomRight = PixelCoordinates.getPixelOrFallback(source, width, height, left + 1, top + 1, original);

        // Multiply the horizontal and vertical shares to obtain each corner's share.
        // The closer the sample is to a corner, the larger its share.
        // Also multiply by opacity: invisible pixels should contribute no color,
        // and partially transparent pixels should contribute less color.
        double topLeftWeight = (1 - fractionX) * (1 - fractionY) * ARGB.getChannelValue(topLeft, ALPHA_SHIFT);
        double topRightWeight = fractionX * (1 - fractionY) * ARGB.getChannelValue(topRight, ALPHA_SHIFT);
        double bottomLeftWeight = (1 - fractionX) * fractionY * ARGB.getChannelValue(bottomLeft, ALPHA_SHIFT);
        double bottomRightWeight = fractionX * fractionY * ARGB.getChannelValue(bottomRight, ALPHA_SHIFT);

        // Opacity changes the sum of the weights. Divide by that sum below to
        // obtain an average, rather than accidentally darkening the color.
        double totalWeight = topLeftWeight + topRightWeight + bottomLeftWeight + bottomRightWeight;

        // If every contributing pixel is invisible, there is no visible color
        // to borrow. Keep the original channel and avoid dividing by zero.
        if (totalWeight == 0) {
            return ARGB.getChannelValue(original, shift);
        }

        double weightedChannel = topLeftWeight * ARGB.getChannelValue(topLeft, shift)
                + topRightWeight * ARGB.getChannelValue(topRight, shift)
                + bottomLeftWeight * ARGB.getChannelValue(bottomLeft, shift)
                + bottomRightWeight * ARGB.getChannelValue(bottomRight, shift);

        return (int) Math.round(weightedChannel / totalWeight);
    }

    /**
     * Blends two pixels by their distance from a fractional source position and their opacity.
     *
     * See the developer guide, "Shared resources and effect contracts — PixelInterpolation".
     * @param leftPixel packed ARGB pixel on the left
     * @param rightPixel packed ARGB pixel on the right
     * @param rightWeight fraction of the distance from left to right [0, 1)
     * @return blended color and opacity; identical pixels are retained exactly,
     *         otherwise zero rounded opacity returns transparent black
     */
    public static int blendTwoPixels(int leftPixel, int rightPixel, double rightWeight) {
        if (rightWeight == 0 || leftPixel == rightPixel) {
            return leftPixel;
        }

        // Standard linear interpolation, weighted by alpha so invisible colors do not bleed
        // into visible pixels. Each opacity contributes according to distance from the sample.
        // The shared ARGB constants describe Java ColorModel.getRGBdefault()'s channel layout.
        double leftAlphaWeight = ARGB.getAlpha(leftPixel) * (1 - rightWeight);
        double rightAlphaWeight = ARGB.getAlpha(rightPixel) * rightWeight;
        double blendedAlpha = leftAlphaWeight + rightAlphaWeight;
        int result = (int) Math.round(blendedAlpha) << ALPHA_SHIFT;

        if (result == 0) {
            return 0;
        }

        // Divide the opacity-weighted red, green and blue sums by the total opacity weight
        // to recover ordinary RGB values. The mask selects one 8-bit channel at a time.
        for (int channelShift = RED_SHIFT; channelShift >= BLUE_SHIFT; channelShift -= BITS_PER_CHANNEL) {
            int value = (int) Math.round((ARGB.getChannelValue(leftPixel, channelShift) * leftAlphaWeight
                    + ARGB.getChannelValue(rightPixel, channelShift) * rightAlphaWeight) / blendedAlpha);
            result |= value << channelShift;
        }

        return result;
    }

    /**
     * Blends four neighboring pixels according to their distance and opacity.
     *
     * See the developer guide, "Shared resources and effect contracts — PixelInterpolation".
     * @param topLeft top-left packed ARGB pixel
     * @param topRight top-right packed ARGB pixel
     * @param bottomLeft bottom-left packed ARGB pixel
     * @param bottomRight bottom-right packed ARGB pixel
     * @param topLeftWeight top-left share of the blend in [0, 1]
     * @param topRightWeight top-right share of the blend in [0, 1]
     * @param bottomLeftWeight bottom-left share of the blend in [0, 1]
     * @param bottomRightWeight bottom-right share of the blend; all four shares sum to 1
     * @return blended packed ARGB pixel; identical pixels are retained exactly,
     *         otherwise zero rounded opacity returns transparent black
     */
    public static int blendFourPixels(int topLeft, int topRight, int bottomLeft, int bottomRight,
                                              double topLeftWeight, double topRightWeight,
                                              double bottomLeftWeight, double bottomRightWeight) {
        if (topLeft == topRight && topLeft == bottomLeft && topLeft == bottomRight) {
            return topLeft;
        }

        // Opacity-weighted bilinear interpolation: invisible pixels must not tint visible pixels.
        // Multiplying each distance weight by its alpha gives its contribution to the output opacity.
        topLeftWeight *= ARGB.getAlpha(topLeft);
        topRightWeight *= ARGB.getAlpha(topRight);
        bottomLeftWeight *= ARGB.getAlpha(bottomLeft);
        bottomRightWeight *= ARGB.getAlpha(bottomRight);
        double alpha = topLeftWeight + topRightWeight + bottomLeftWeight + bottomRightWeight;
        int result = (int) Math.round(alpha) << ALPHA_SHIFT;

        if (result == 0) {
            return 0;
        }

        // Divide by the combined opacity weight to recover the average visible color in each channel.
        // Use Java's packed ARGB format (see ARGB); alpha was already calculated above.
        for (int channelShift = RED_SHIFT; channelShift >= BLUE_SHIFT; channelShift -= BITS_PER_CHANNEL) {
            int channelValue = (int) Math.round((topLeftWeight * ARGB.getChannelValue(topLeft, channelShift)
                    + topRightWeight * ARGB.getChannelValue(topRight, channelShift)
                    + bottomLeftWeight * ARGB.getChannelValue(bottomLeft, channelShift)
                    + bottomRightWeight * ARGB.getChannelValue(bottomRight, channelShift)) / alpha);
            result |= channelValue << channelShift;
        }
        return result;
    }
}
