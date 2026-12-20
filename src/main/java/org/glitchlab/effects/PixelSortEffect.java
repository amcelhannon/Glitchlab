package org.glitchlab.effects;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.thresholds.PixelSortThresholds;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.internal.ARGB;
import org.glitchlab.internal.ColorMath;
import org.glitchlab.internal.ImageSupport;
import org.glitchlab.internal.ParameterValidation;
import org.glitchlab.internal.PixelCoordinates;
import org.glitchlab.internal.ProceduralRandom;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Objects;

// Packed pixel layout: Java ColorModel.getRGBdefault(), documented in ARGB.

/** Rearranges consecutive square blocks by representative luma or hue without changing their pixels. */
public final class PixelSortEffect implements FrameEffect<PixelSortEffect.Parameters> {
    /** A run must contain at least two blocks to reorder them. */
    private static final int MINIMUM_SORTABLE_BLOCKS = 2;
    /** Smallest technically valid square side length. */
    public static final int MINIMUM_BLOCK_SIZE_PIXELS = 1;
    /** Seeded property address for horizontal run selection. */
    private static final long HORIZONTAL_RANDOM_PROPERTY = 0;
    /** Independent seeded property address for vertical run selection. */
    private static final long VERTICAL_RANDOM_PROPERTY = 1;

    // Java Color.RGBtoHSB returns hue, saturation and brightness, in that order.
    // https://docs.oracle.com/en/java/javase/21/docs/api/java.desktop/java/awt/Color.html#RGBtoHSB(int,int,int,float[])
    /** Number of components written by Color.RGBtoHSB. */
    private static final int HSB_COMPONENT_COUNT = 3;
    /** Index of hue in the HSB conversion result. */
    private static final int HUE_INDEX = 0;

    /**
     * Creates a stateless pixel sorting effect.
     * See the developer guide, "Ordinary effects — PixelSortEffect".
     */
    public PixelSortEffect() {}

    /**
     * Sorts runs of complete square blocks along rows or columns of a block grid.
     * The representative color is the rounded arithmetic mean of RGB channels;
     * any fully transparent pixel makes its entire block an eligibility barrier.
     * The seed selects runs independently of elapsed time. Incomplete edge blocks
     * stay untouched, and size one uses this very same algorithm.
     * @param input original image, left unchanged
     * @param parameters block size, sorting and eligibility settings
     * @param context renderer seed and elapsed time (only seed is used)
     * @return independently owned source-sized ARGB image
     */
    @Override
    public BufferedImage apply(BufferedImage input, Parameters parameters, EffectContext context) {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(context, "context");
        BufferedImage output = ImageSupport.createARGBCopy(input);
        int blockSize = parameters.blockSizePixels();
        int columns = output.getWidth() / blockSize;
        int rows = output.getHeight() / blockSize;
        boolean vertical = parameters.axis() == Axis.VERTICAL;
        int lineLength = vertical ? rows : columns;
        int lineCount = vertical ? columns : rows;
        int maximumRunLength = (int) Math.round(lineLength * parameters.maxRunFraction());
        if (maximumRunLength < MINIMUM_SORTABLE_BLOCKS || lineCount == 0
                || parameters.runActivationProbability() == 0) {
            return output;
        }
        int width = output.getWidth();
        int[] pixels = ImageSupport.getWritableARGBPixels(output);
        int[] representatives = new int[lineLength];
        // A run contains only complete disjoint blocks; its storage cannot exceed the image.
        int[] originalRun = new int[Math.multiplyExact(maximumRunLength, Math.multiplyExact(blockSize, blockSize))];
        long[] sortingKeys = new long[maximumRunLength];
        float[] hsb = new float[HSB_COMPONENT_COUNT];
        int blockStride = vertical ? blockSize * width : blockSize;
        int lineStride = vertical ? blockSize : blockSize * width;
        for (int line = 0; line < lineCount; line++) {
            int lineStart = line * lineStride;
            for (int position = 0; position < lineLength; position++) {
                representatives[position] = calculateRepresentativeColor(pixels,
                        lineStart + position * blockStride, width, blockSize);
            }
            int position = 0;
            while (position < lineLength) {
                int runStart = position;
                while (position < lineLength && position - runStart < maximumRunLength
                        && isBlockEligible(representatives[position], parameters)) {
                    position++;
                }
                int count = position - runStart;
                if (count == 0) {
                    position++;
                } else if (count >= MINIMUM_SORTABLE_BLOCKS
                        && isRunSelected(context.seed(), line, runStart, parameters)) {
                    sortBlockRun(pixels, lineStart + runStart * blockStride, blockStride,
                            width, blockSize, count, representatives, runStart,
                            parameters, originalRun, sortingKeys, hsb);
                }
            }
        }
        return output;
    }

    /**
     * Averages encoded RGB channels with nearest-integer rounding. Using long
     * accumulators avoids overflow even for a large complete block. An alpha-zero
     * member prevents the block from moving, preserving transparent barriers.
     * @param pixels packed ARGB image
     * @param start first pixel of a complete block
     * @param width image row stride
     * @param blockSize square side length in pixels
     * @return opaque representative RGB, or zero for an ineligible transparent block
     */
    private static int calculateRepresentativeColor(int[] pixels, int start, int width, int blockSize) {
        long red = 0, green = 0, blue = 0;
        for (int row = 0; row < blockSize; row++) {
            for (int column = 0; column < blockSize; column++) {
                int pixel = pixels[start + row * width + column];
                if (ARGB.getAlpha(pixel) == 0) return 0;
                red += ARGB.getRed(pixel);
                green += ARGB.getGreen(pixel);
                blue += ARGB.getBlue(pixel);
            }
        }
        long area = (long) blockSize * blockSize;
        return ARGB.packPixel(ARGB.MAX_CHANNEL_VALUE, (int) ((red + area / 2) / area),
                (int) ((green + area / 2) / area), (int) ((blue + area / 2) / area));
    }

    /**
     * Tests eligibility using representative luma even when sorting by hue.
     * @param representative opaque block color or transparent barrier sentinel
     * @param parameters inclusive normalized luma window
     * @return true if the block may participate in a sorted run
     */
    private static boolean isBlockEligible(int representative, Parameters parameters) {
        if (ARGB.getAlpha(representative) == 0) return false;
        double luma = ColorMath.calculateNormalizedLuma(representative);
        return luma >= parameters.minimumLuma() && luma <= parameters.maximumLuma();
    }

    /**
     * Selects a run using a repeatable random value tied to its starting position.
     * See the developer guide, "Ordinary effects — PixelSortEffect".
     * @param seed random seed
     * @param line row or column number, nonnegative
     * @param runStart position of the first block along that line, nonnegative
     * @param parameters axis and probability of sorting each run
     * @return true if this run is selected
     */
    private static boolean isRunSelected(long seed, int line, int runStart, Parameters parameters) {
        // Store the line number in the upper 32 bits and the starting position in the lower 32.
        // This is a logical line/run address, not an image x/y position. It is independent of line length.
        long runId = PixelCoordinates.packCoordinates(runStart, line);
        long property = parameters.axis() == Axis.VERTICAL ? VERTICAL_RANDOM_PROPERTY : HORIZONTAL_RANDOM_PROPERTY;
        // ProceduralRandom uses Stafford's Mix13; see its source and the README mathematical attributions.
        return ProceduralRandom.stableRandom(seed, runId, property) < parameters.runActivationProbability();
    }

    /**
     * Snapshots complete blocks, sorts their stable representative keys, then copies
     * each original block to its new position without altering any member pixel.
     * @param pixels writable ARGB image
     * @param start first pixel of the run
     * @param stride distance between block starts along the active axis
     * @param width image row stride
     * @param blockSize side length of each block
     * @param count number of complete blocks in the run
     * @param representatives representative colors of the current block line
     * @param runStart first representative index in the run
     * @param parameters sorting metric and order
     * @param originalRun reusable block-major pixel storage
     * @param sortingKeys reusable stable keys
     * @param hsb reusable hue conversion array
     */
    private static void sortBlockRun(int[] pixels, int start, int stride, int width,
                                     int blockSize, int count, int[] representatives, int runStart,
                                     Parameters parameters, int[] originalRun, long[] sortingKeys, float[] hsb) {
        int area = blockSize * blockSize;
        for (int offset = 0; offset < count; offset++) {
            for (int row = 0; row < blockSize; row++) {
                System.arraycopy(pixels, start + offset * stride + row * width,
                        originalRun, offset * area + row * blockSize, blockSize);
            }
            sortingKeys[offset] = createSortingKey(representatives[runStart + offset], offset, parameters, hsb);
        }
        Arrays.sort(sortingKeys, 0, count);
        for (int offset = 0; offset < count; offset++) {
            int originalOffset = (int) sortingKeys[offset];
            for (int row = 0; row < blockSize; row++) {
                System.arraycopy(originalRun, originalOffset * area + row * blockSize,
                        pixels, start + offset * stride + row * width, blockSize);
            }
        }
    }

    /**
     * Creates a number used to decide where a pixel belongs in the sorted run.
     * Its upper 32 bits store the luma or hue used for sorting. Its lower 32 bits
     * store the pixel's original position, so pixels with equal luma or hue stay
     * in their original order, even when sorting from high to low.
     * See the developer guide, "Ordinary effects — PixelSortEffect".
     * @param pixel packed ARGB pixel
     * @param originalOffset nonnegative original position within the run
     * @param parameters comparison method and sort order
     * @param hsb reusable hue, saturation and brightness array
     * @return nonnegative long that sorts by luma or hue first, then original position
     */
    private static long createSortingKey(int pixel, int originalOffset, Parameters parameters, float[] hsb) {
        int colorValue;
        if (parameters.metric() == Metric.LUMA) {
            // BT.601 integer-weighted luma preserves exact luma ties; see ColorMath.
            colorValue = ColorMath.calculateIntegerLumaSum(pixel);
        } else {
            colorValue = calculateHueSortingValue(pixel, hsb);
        }

        // Reverse the comparison value, not the original position, for descending order.
        if (parameters.order() == Order.DESCENDING) {
            colorValue = Integer.MAX_VALUE - colorValue;
        }
        // Move the color value into the upper 32 bits, then add the original position
        // in the lower 32 bits. Both fields are nonnegative, so signed long sorting compares
        // color first and the original offset second. Reversing only the color field keeps ties stable.
        return ((long) colorValue << Integer.SIZE) | originalOffset;
    }

    /**
     * Converts hue into an integer with the same ordering as the original hue value.
     * See the developer guide, "Ordinary effects — PixelSortEffect".
     * @param pixel packed ARGB pixel; opacity is ignored
     * @param hsb reusable array for Java's RGB-to-HSB conversion
     * @return ordered integer representation of hue bits, not a hue angle or quantized hue
     */
    private static int calculateHueSortingValue(int pixel, float[] hsb) {
        int red = ARGB.getRed(pixel);
        int green = ARGB.getGreen(pixel);
        int blue = ARGB.getBlue(pixel);
        float hue = Color.RGBtoHSB(red, green, blue, hsb)[HUE_INDEX];

        // For nonnegative finite floats, the IEEE 754 bit patterns increase with the value.
        // Java HSB hue is finite and nonnegative, including zero for grayscale. With the sign bit clear,
        // the exponent and fraction fields preserve numeric order. This does not hold for negative floats.
        // Keeping those bits as an integer avoids rounding away hue distinctions.
        // Java Float.floatToIntBits documents the representation:
        // https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Float.html#floatToIntBits(float)
        return Float.floatToIntBits(hue);
    }

    /** Direction of consecutive pixel groups. */
    public enum Axis {
        /** Sort along image rows. */
        HORIZONTAL,
        /** Sort along image columns. */
        VERTICAL
    }
    /** The color property used to compare pixels. */
    public enum Metric {
        /** Order by luma. */
        LUMA,
        /** Order by hue. */
        HUE
    }
    /** Whether smaller or larger comparison values come first. */
    public enum Order {
        /** Sort from lower to higher metric values. */
        ASCENDING,
        /** Sort from higher to lower metric values. */
        DESCENDING
    }

    /**
     * Settings for luma-selected block sorting.
     * @param axis direction of the runs
     * @param metric luma or hue comparison
     * @param order increasing or decreasing comparison values
     * @param minimumLuma inclusive lower normalized luma limit [0, 1], regardless of metric
     * @param maximumLuma inclusive upper normalized luma limit [0, 1], regardless of metric
     * @param maxRunFraction requested run-length cap relative to row or column length [0, 1], rounded to complete blocks
     * @param runActivationProbability probability of sorting each eligible run of at least two blocks [0, 1]
     * @param blockSizePixels positive side length of each complete square block in pixels
     */
    public record Parameters(
            @ParameterInfo(description = "Direction of consecutive block runs.")
            Axis axis,
            @ParameterInfo(description = "Compare representative block colors by luma or hue.")
            Metric metric,
            @ParameterInfo(description = "Sorting order within eligible runs.")
            Order order,
            @ParameterInfo(description = "Inclusive lower luma eligibility limit.",
                    unit = "normalized luma",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    technicalNote = "Must not exceed maximumLuma.",
                    thresholds = PixelSortThresholds.class,
                    artisticRange = "minimumLuma",
                    artisticNote = "Matching automatic modes produce a symmetric window.")
            double minimumLuma,
            @ParameterInfo(description = "Inclusive upper luma eligibility limit.",
                    unit = "normalized luma",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    technicalNote = "Must not be below minimumLuma.",
                    thresholds = PixelSortThresholds.class,
                    artisticRange = "maximumLuma",
                    artisticNote = "Matching automatic modes produce a symmetric window.")
            double maximumLuma,
            @ParameterInfo(description = "Maximum consecutive complete blocks in each run, relative to the active dimension.",
                    unit = "fraction of active image dimension",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = PixelSortThresholds.class,
                    artisticRange = "maxRunFraction")
            double maxRunFraction,
            @ParameterInfo(description = "Probability of selecting each eligible run.",
                    unit = "probability",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = PixelSortThresholds.class,
                    artisticRange = "runActivationProbability")
            double runActivationProbability,
            @ParameterInfo(description = "Square side length; incomplete boundary blocks remain untouched.",
                    unit = "pixels", minimum = MINIMUM_BLOCK_SIZE_PIXELS, maximum = Integer.MAX_VALUE,
                    thresholds = PixelSortThresholds.class, artisticRange = "blockSizePixels")
            int blockSizePixels) {
        /**
         * Validates the selection settings and luma window.
         * See the developer guide, "Ordinary effects — PixelSortEffect".
         * @param axis direction of the runs
         * @param metric luma or hue comparison
         * @param order sorting order
         * @param minimumLuma inclusive lower normalized luma limit
         * @param maximumLuma inclusive upper normalized luma limit
         * @param maxRunFraction requested run-length cap relative to the active dimension
         * @param runActivationProbability probability of selecting each sortable run
         * @param blockSizePixels positive square side length in pixels
         * @throws NullPointerException if an enum setting is null
         * @throws IllegalArgumentException if a fraction is invalid or the luma limits are reversed
         */
        public Parameters {
            Objects.requireNonNull(axis, "axis");
            Objects.requireNonNull(metric, "metric");
            Objects.requireNonNull(order, "order");
            ParameterValidation.validateNormalizedValue(minimumLuma, "minimumLuma");
            ParameterValidation.validateNormalizedValue(maximumLuma, "maximumLuma");
            ParameterValidation.validateNormalizedValue(maxRunFraction, "maxRunFraction");
            ParameterValidation.validateNormalizedValue(runActivationProbability, "runActivationProbability");
            if (blockSizePixels < MINIMUM_BLOCK_SIZE_PIXELS) {
                throw new IllegalArgumentException("Block size must be positive");
            }
            if (minimumLuma > maximumLuma) {
                throw new IllegalArgumentException("Luma limits must be ordered");
            }
        }
    }
}
