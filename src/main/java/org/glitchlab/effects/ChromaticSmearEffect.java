package org.glitchlab.effects;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.internal.ARGB;
import org.glitchlab.internal.ColorMath;
import org.glitchlab.internal.ImageSupport;
import org.glitchlab.internal.InterpolationMath;
import org.glitchlab.internal.ParameterValidation;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.thresholds.ChromaticSmearThresholds;
import org.glitchlab.internal.ProceduralRandom;

import java.awt.image.BufferedImage;
import java.util.Objects;

// Java packed ARGB layout: ColorModel.getRGBdefault(); see ARGB and the README mathematical attributions.
import static org.glitchlab.internal.ARGB.MAX_CHANNEL_VALUE;

/**
 * Spreads color in a chosen direction while retaining each visible pixel's encoded
 * brightness (luma), up to RGB rounding. Averages nearby color differences rather
 * than RGB values, then reconstructs RGB using the original luma. ColorMath reduces
 * the requested color difference if necessary to keep all channels in range. This
 * creates a color trail rather than a blur of brightness. Opacity is unchanged.
 */
public final class ChromaticSmearEffect implements FrameEffect<ChromaticSmearEffect.Parameters> {
    /** Creates a stateless chromatic smear renderer. */
    public ChromaticSmearEffect() {}


    // Existing artistic settings; the original rationale for these exact values is undocumented.
    /** Rate of the changing trail-length control samples. */
    private static final double LENGTH_RATE_HZ = 2;
    /** Shortest multiplier applied to the requested trail length. */
    private static final double MINIMUM_LENGTH_MULTIPLIER = 0.8;
    /** Width of the multiplier interval above its minimum. */
    private static final double LENGTH_VARIATION = 0.2;
    // Weight decreases from 1 at the current pixel to 1 - TRAIL_FALLOFF at the trail end.
    /** Linear loss of influence from the near to the far end of a trail. */
    private static final double TRAIL_FALLOFF = 0.85;

    // Random identifiers for the single image-wide trail-length variation.
    /** Seeded feature address for the whole-image trail. */
    private static final long IMAGE_FEATURE_ID = 0;
    /** Seeded property address for the length multiplier. */
    private static final long LENGTH_PROPERTY_ID = 0;

    /**
     * Spreads color in the requested direction while preserving the input image.
     * See the developer guide, "Ordinary effects — ChromaticSmearEffect".
     * @param input source image
     * @param parameters trail length, strength and direction
     * @param context EffectContext record [random seed, elapsed time]
     * @return independent ARGB image with the same dimensions as the input
     */
    @Override
    public BufferedImage apply(BufferedImage input, Parameters parameters, EffectContext context) {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(context, "context");

        BufferedImage output = ImageSupport.createARGBCopy(input);
        if (parameters.lengthFraction() == 0 || parameters.strength() == 0) {
            return output;
        }

        smearImageLines(output, parameters, context);
        return output;
    }

    /**
     * Applies the smear to each row or column of the output image.
     * See the developer guide, "Ordinary effects — ChromaticSmearEffect".
     * @param output independently owned image to modify
     * @param parameters trail length, strength and direction
     * @param context EffectContext record [random seed, elapsed time]
     */
    private static void smearImageLines(BufferedImage output, Parameters parameters,
                                        EffectContext context) {
        Direction direction = parameters.direction();
        boolean vertical = direction == Direction.UP || direction == Direction.DOWN;
        boolean reverse = direction == Direction.LEFT || direction == Direction.UP;
        boolean bidirectional = direction == Direction.BIDIRECTIONAL;

        int width = output.getWidth();
        int height = output.getHeight();
        int lineLength = vertical ? height : width;
        int lineCount = vertical ? width : height;
        if (lineLength == 1) {
            return;
        }

        double trailLength = calculateTrailLengthInPixels(parameters.lengthFraction(), lineLength, context);
        int[] pixels = ImageSupport.getWritableARGBPixels(output);
        LineColorSums originalLineSums = new LineColorSums(lineLength);

        // Walk each row or column in the direction of the smear, so earlier pixels
        // supply the color trail. Reversing the traversal handles left and up.
        int pixelStride = vertical ? width : 1;
        if (reverse) {
            pixelStride = -pixelStride;
        }

        for (int line = 0; line < lineCount; line++) {
            int firstPixel = getFirstPixelIndex(line, width, lineLength, vertical, reverse);
            captureOriginalLineColors(pixels, firstPixel, pixelStride, lineLength, originalLineSums);
            smearLine(pixels, firstPixel, pixelStride, lineLength, originalLineSums,
                    trailLength, parameters.strength(), bidirectional);
        }
    }

    /**
     * Builds cumulative sums of original opacity and color differences for one line before it is edited.
     * See the developer guide, "Ordinary effects — ChromaticSmearEffect".
     * @param pixels packed ARGB pixel array
     * @param firstPixel array index of the first pixel in traversal order
     * @param pixelStride signed difference between consecutive pixel indices
     * @param lineLength number of pixels in the row or column
     * @param colors reusable sums, overwritten in traversal order
     */
    private static void captureOriginalLineColors(int[] pixels, int firstPixel, int pixelStride,
                                                   int lineLength, LineColorSums colors) {
        // Read the whole line before editing it; otherwise newly smeared colors
        // would feed back into later pixels and spread farther than requested.
        for (int position = 0; position < lineLength; position++) {
            int pixel = pixels[getPixelIndex(firstPixel, position, pixelStride)];
            double opacity = ARGB.getAlpha(pixel) / (double) MAX_CHANNEL_VALUE;
            // BT.601 luma: see ColorMath for the formula and source.
            double luma = ColorMath.calculateLuma(pixel);

            // Subtract brightness from red and blue to isolate color (chroma).
            // Weight these differences by opacity so transparent colors do not bleed.
            colors.opacity.addValue(position, opacity);
            colors.redChroma.addValue(position, opacity * (ARGB.getRed(pixel) - luma));
            colors.blueChroma.addValue(position, opacity * (ARGB.getBlue(pixel) - luma));
        }
    }

    /**
     * Replaces the colors along one line using the original color sums, preserving each pixel's luma and alpha.
     * See the developer guide, "Ordinary effects — ChromaticSmearEffect".
     * @param pixels packed ARGB pixel array to modify
     * @param firstPixel array index of the first pixel in traversal order
     * @param pixelStride signed difference between consecutive pixel indices
     * @param lineLength number of pixels in the row or column
     * @param colors cumulative sums of the unmodified line
     * @param trailLength maximum sampling distance in pixels, possibly fractional
     * @param strength fraction of original color replaced by trail color [0, 1]
     * @param bidirectional whether to sample from both sides of each pixel
     */
    private static void smearLine(int[] pixels, int firstPixel, int pixelStride, int lineLength,
                                  LineColorSums colors, double trailLength, double strength,
                                  boolean bidirectional) {
        // Trail length is the maximum distance from a pixel to its color sources.
        // Blend the neighboring whole-pixel lengths so a changing trail grows smoothly
        // instead of jumping by a whole pixel at a time.
        int shorterLength = (int) Math.floor(trailLength);
        int longerLength = (int) Math.ceil(trailLength);
        double fractionalTrailLength = trailLength - shorterLength;

        for (int position = 0; position < lineLength; position++) {
            int index = getPixelIndex(firstPixel, position, pixelStride);
            int pixel = pixels[index];
            if (ARGB.getAlpha(pixel) == 0) {
                continue;
            }

            // BT.601 luma: see ColorMath for the formula and source.
            double luma = ColorMath.calculateLuma(pixel);
            double originalRedChroma = ARGB.getRed(pixel) - luma;
            double originalBlueChroma = ARGB.getBlue(pixel) - luma;

            // Divide weighted color totals by total opacity-and-distance weight to obtain average
            // color differences. In exact arithmetic, the visible center contributes
            // positive opacity with distance weight 1, so the denominator is nonzero.
            double shorterOpacityWeightSum = colors.opacity.getWeightedTrailSum(position, shorterLength, bidirectional);
            double longerOpacityWeightSum = colors.opacity.getWeightedTrailSum(position, longerLength, bidirectional);
            double shorterRed = calculateAverageTrailChroma(colors.redChroma, position,
                    shorterLength, bidirectional, shorterOpacityWeightSum);
            double longerRed = calculateAverageTrailChroma(colors.redChroma, position,
                    longerLength, bidirectional, longerOpacityWeightSum);
            double shorterBlue = calculateAverageTrailChroma(colors.blueChroma, position,
                    shorterLength, bidirectional, shorterOpacityWeightSum);
            double longerBlue = calculateAverageTrailChroma(colors.blueChroma, position,
                    longerLength, bidirectional, longerOpacityWeightSum);

            double redChroma = blendTrailWithOriginalColor(originalRedChroma, shorterRed,
                    longerRed, fractionalTrailLength, strength);
            double blueChroma = blendTrailWithOriginalColor(originalBlueChroma, shorterBlue,
                    longerBlue, fractionalTrailLength, strength);
            // Preserve BT.601 luma while changing color; see ColorMath.
            pixels[index] = ColorMath.reconstructPixelAtLuma(pixel, luma, redChroma, blueChroma);
        }
    }

    /**
     * Calculates a trail's average color difference for one channel, accounting for
     * both distance from the center and opacity of the original samples.
     * See the developer guide, "Ordinary effects — ChromaticSmearEffect".
     * @param chromaSums cumulative sums of opacity-weighted channel differences
     * @param center position of the receiving pixel along the line
     * @param trailLength maximum whole-pixel sampling distance
     * @param bidirectional whether to include both sides of the center
     * @param opacityWeightSum positive sum of opacity multiplied by distance weight
     * @return weighted average channel difference (channel value minus luma)
     */
    private static double calculateAverageTrailChroma(WeightedTrailSums chromaSums, int center,
                                                       int trailLength, boolean bidirectional,
                                                       double opacityWeightSum) {
        return chromaSums.getWeightedTrailSum(center, trailLength, bidirectional) / opacityWeightSum;
    }

    /**
     * Blends the colors from the nearest shorter and longer trails to account for
     * fractional trail lengths, then mixes that color with the original pixel color.
     * See the developer guide, "Ordinary effects — ChromaticSmearEffect".
     * @param originalChroma original channel value minus luma
     * @param shorterTrailChroma average color difference for the shorter trail
     * @param longerTrailChroma average color difference for the longer trail
     * @param lengthFraction fractional part of the requested trail length [0, 1]
     * @param strength fraction of original color replaced [0, 1]
     * @return blended color difference for one color channel
     */
    private static double blendTrailWithOriginalColor(double originalChroma, double shorterTrailChroma,
                                                       double longerTrailChroma, double lengthFraction,
                                                       double strength) {
        // Linear interpolation: a * (1 - t) + b * t, written as a + t * (b - a).
        // First blend the two trail lengths, then move the original color toward
        // the resulting trail color by the requested strength [0, 1].
        double trailChroma = InterpolationMath.interpolateLinearly(shorterTrailChroma, longerTrailChroma, lengthFraction);
        return InterpolationMath.interpolateLinearly(originalChroma, trailChroma, strength);
    }

    /**
     * Converts the requested fraction of the image width or height into a trail
     * length in pixels, then varies that length smoothly over time.
     * See the developer guide, "Ordinary effects — ChromaticSmearEffect".
     * @param lengthFraction requested maximum length relative to the image axis [0, 1]
     * @param lineLength number of pixels along that axis
     * @param context EffectContext record [random seed, elapsed time]
     * @return time-varying trail length in pixels
     */
    private static double calculateTrailLengthInPixels(double lengthFraction, int lineLength, EffectContext context) {
        // Multiply the requested fraction by the row or column length to get pixels.
        // Smooth randomness varies that length between MINIMUM_LENGTH_MULTIPLIER and
        // MINIMUM_LENGTH_MULTIPLIER + LENGTH_VARIATION of the requested maximum.
        // ProceduralRandom uses Stafford's Mix13 and cubic smoothstep; see its sources.
        double random = ProceduralRandom.smoothRandom(context.seed(), IMAGE_FEATURE_ID,
                LENGTH_PROPERTY_ID, context.elapsedTimeSeconds(), LENGTH_RATE_HZ);
        return lengthFraction * lineLength * (MINIMUM_LENGTH_MULTIPLIER + LENGTH_VARIATION * random);
    }

    /**
     * Locates the first pixel of a row or column in the requested traversal direction.
     * See the developer guide, "Ordinary effects — ChromaticSmearEffect".
     * @param line row or column number, starting at zero
     * @param width image width in pixels
     * @param lineLength number of pixels in the row or column
     * @param vertical whether the line is a column
     * @param reverse whether traversal starts at the far end
     * @return index in the packed ARGB pixel array
     */
    private static int getFirstPixelIndex(int line, int width, int lineLength,
                                           boolean vertical, boolean reverse) {
        // The pixel array stores rows consecutively. An index is y * width + x.
        int startPosition = reverse ? lineLength - 1 : 0;
        if (vertical) {
            // The line number is the column; the start position is the row.
            return startPosition * width + line;
        }
        // The line number is the row; the start position is the column.
        return line * width + startPosition;
    }

    /**
     * Converts a position along a traversed line into an index in the image pixel array.
     * See the developer guide, "Ordinary effects — ChromaticSmearEffect".
     * @param firstPixel array index of the first pixel in the line
     * @param position zero-based position along the line
     * @param pixelStride signed difference between consecutive pixel indices
     * @return array index of the requested pixel
     */
    private static int getPixelIndex(int firstPixel, int position, int pixelStride) {
        // A stride is the distance in the pixel array between consecutive line pixels:
        // one entry horizontally or one image-width vertically, signed for direction.
        return firstPixel + position * pixelStride;
    }

    /** Reusable cumulative sums for the original opacity and color differences in one line. */
    private static final class LineColorSums {
        /** Cumulative opacity values used to normalize the trail color. */
        private final WeightedTrailSums opacity;
        /** Cumulative opacity-weighted red color differences. */
        private final WeightedTrailSums redChroma;
        /** Cumulative opacity-weighted blue color differences. */
        private final WeightedTrailSums blueChroma;

        /**
         * Allocates reusable sums for opacity and the red and blue color differences.
         * See the developer guide, "Ordinary effects — ChromaticSmearEffect".
         * @param lineLength number of pixels in a row or column
         */
        LineColorSums(int lineLength) {
            opacity = new WeightedTrailSums(lineLength);
            redChroma = new WeightedTrailSums(lineLength);
            blueChroma = new WeightedTrailSums(lineLength);
        }
    }

    /**
     * A linearly weighted trail gives nearby pixels more influence than distant ones.
     * Their influence decreases at a constant rate with distance, so color fades
     * along the trail. Its weighted sum can be calculated without visiting every pixel.
     * Store cumulative totals of the values and of position multiplied by value;
     * subtracting two cumulative totals gives the sum between those positions.
     * The initial zero in each array lets a range starting at position zero use
     * the same subtraction as any other range. Building the arrays takes time
     * proportional to the line length; each subsequent trail query takes constant time.
     *
     * <p>For a bidirectional trail, the second range excludes the center to avoid
     * counting it twice. Samples outside the image repeat the nearest edge value.
     * The arrays are reused for each original line. Subtracting large, nearly equal
     * cumulative sums can lose precision, especially for short trails near the end
     * of a long line. This helper remains local to the effect's falloff and edge policy.
     * See the developer guide for the derivation and worked examples.</p>
     */
    private static final class WeightedTrailSums {
        /** Prefix totals of the sample values themselves. */
        private final double[] valueSums;
        /** Prefix totals of position multiplied by sample value. */
        private final double[] positionWeightedSums;
        /** Value repeated for samples beyond the starting edge. */
        private double firstValue;
        /** Value repeated for samples beyond the ending edge. */
        private double lastValue;

        /**
         * Allocates cumulative-sum arrays for a single quantity along a line.
         * See the developer guide, "Ordinary effects — ChromaticSmearEffect".
         * @param length number of pixels in the line
         */
        WeightedTrailSums(int length) {
            valueSums = new double[length + 1];
            positionWeightedSums = new double[length + 1];
        }

        /**
         * Records a value and its position-weighted contribution in the cumulative sums.
         * Call once for each position in increasing order, starting at zero, before querying a trail.
         * See the developer guide, "Ordinary effects — ChromaticSmearEffect".
         * @param position zero-based position along the line
         * @param value opacity or opacity-weighted color difference at that position
         */
        void addValue(int position, double value) {
            if (position == 0) {
                firstValue = value;
            }
            lastValue = value;
            // Slot position + 1 includes the current sample; slot position does not.
            // This permits an inclusive range sum using a single subtraction.
            valueSums[position + 1] = valueSums[position] + value;
            positionWeightedSums[position + 1] = positionWeightedSums[position] + position * value;
        }

        /**
         * Returns the sum of values along a trail, giving nearer pixels more influence than distant ones.
         * Uses cumulative sums instead of visiting every pixel; repeats the nearest edge value outside the line.
         * See the developer guide, "Ordinary effects — ChromaticSmearEffect".
         * @param center zero-based position of the pixel receiving the trail
         * @param trailLength maximum distance in whole pixels; zero includes only the center
         * @param bidirectional whether to include both sides of the center
         * @return distance-weighted sum, not an average
         */
        double getWeightedTrailSum(int center, int trailLength, boolean bidirectional) {
            double current = valueSums[center + 1] - valueSums[center];
            if (trailLength == 0) {
                return current;
            }

            // A pixel at distance d contributes weight 1 - TRAIL_FALLOFF * d / trailLength.
            // For earlier pixels, d = center - position. Expanding the weighted
            // sum gives sum(value) - falloffPerPixel * (center * sum(value) - sum(position * value)).
            // Both cumulative sums are available by subtraction, avoiding a loop over the trail.
            double falloffPerPixel = TRAIL_FALLOFF / trailLength;
            int start = Math.max(0, center - trailLength);
            double earlierSum = valueSums[center + 1] - valueSums[start];
            double earlierPositionSum = positionWeightedSums[center + 1] - positionWeightedSums[start];
            double result = earlierSum - falloffPerPixel * (center * earlierSum - earlierPositionSum);
            result += firstValue * calculateRepeatedEdgeWeight(center, trailLength, falloffPerPixel);

            if (bidirectional) {
                // The other side uses distance position - center instead of center - position.
                // Exclude the center here because it already contributed to the first sum.
                int lastIndex = valueSums.length - 2;
                int end = (int) Math.min(lastIndex, (long) center + trailLength);
                double laterSum = valueSums[end + 1] - valueSums[center + 1];
                double laterPositionSum = positionWeightedSums[end + 1] - positionWeightedSums[center + 1];
                result += laterSum - falloffPerPixel * (laterPositionSum - center * laterSum);
                result += lastValue * calculateRepeatedEdgeWeight(lastIndex - center, trailLength, falloffPerPixel);
            }
            return result;
        }

        /**
         * Calculates the total weight of samples outside the line so the nearest edge value can be repeated.
         * See the developer guide, "Ordinary effects — ChromaticSmearEffect".
         * @param edgeDistance distance from the center to the edge pixel
         * @param trailLength maximum distance in whole pixels
         * @param falloffPerPixel decrease in weight for each additional pixel of distance
         * @return sum of the weights of samples beyond that edge
         */
        private static double calculateRepeatedEdgeWeight(int edgeDistance, int trailLength, double falloffPerPixel) {
            if (edgeDistance >= trailLength) {
                return 0;
            }

            // Reuse the nearest edge pixel when the trail extends outside the image.
            // The weights decrease by the same amount at each successive position.
            // An arithmetic sequence sums to its length times its average endpoint weight.
            double missingSamples = trailLength - edgeDistance;
            return missingSamples * (1 - falloffPerPixel * (edgeDistance + 1.0 + trailLength) / 2);
        }
    }

    /** The direction in which color travels; bidirectional spreads horizontally on both sides. */
    public enum Direction {
        /** Extend trails toward the right. */
        RIGHT,
        /** Extend trails toward the left. */
        LEFT,
        /** Extend trails upward. */
        UP,
        /** Extend trails downward. */
        DOWN,
        /** Extend trails on both sides of the source. */
        BIDIRECTIONAL
    }

    /**
     * Immutable manual settings; artistic recommendations do not restrict valid values.
     * @param lengthFraction maximum trail length relative to the selected image axis [0, 1]
     * @param strength fraction of original color (chroma) replaced by trail color [0, 1]
     * @param direction direction of color travel
     */
    public record Parameters(
            @ParameterInfo(description = "Length of the chromatic trail.",
                    unit = "fraction of active image dimension",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = ChromaticSmearThresholds.class,
                    artisticRange = "lengthFraction")
            double lengthFraction,
            @ParameterInfo(description = "Intensity of the chromatic trail.",
                    unit = "fraction",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = ChromaticSmearThresholds.class,
                    artisticRange = "strength")
            double strength,
            @ParameterInfo(description = "Direction of the trail.")
            Direction direction) {
        /**
         * Validates normalized trail length and strength and requires a direction.
         * See the developer guide, "Ordinary effects — ChromaticSmearEffect".
         * @throws IllegalArgumentException if either normalized value is invalid
         * @throws NullPointerException if direction is null
         */
        public Parameters {
            ParameterValidation.validateNormalizedValue(lengthFraction, "lengthFraction");
            ParameterValidation.validateNormalizedValue(strength, "strength");
            Objects.requireNonNull(direction, "direction");
        }
    }
}
