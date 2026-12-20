package org.glitchlab.effects;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.thresholds.ChromaSubsamplingThresholds;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.internal.ARGB;
import org.glitchlab.internal.ColorMath;
import org.glitchlab.internal.ImageSupport;
import org.glitchlab.internal.InterpolationMath;
import org.glitchlab.internal.ParameterValidation;

import java.awt.image.BufferedImage;
import java.util.Objects;

// Java packed ARGB layout: ColorModel.getRGBdefault(); see ARGB and the README mathematical attributions.
import static org.glitchlab.internal.ARGB.MAX_CHANNEL_VALUE;

/**
 * Reduces color detail (chroma) without blurring brightness (luma).
 * Divides the image into rectangular blocks, averages their opacity-weighted
 * chroma differences and combines those differences with each pixel's original luma.
 * Sharp mode uses the containing block for each pixel; interpolated mode blends between block centers.
 */
public final class ChromaSubsamplingEffect implements FrameEffect<ChromaSubsamplingEffect.Parameters> {
    // Computational minimum: every block must contain at least one pixel along each axis.
    /** Smallest block dimension that can contain a pixel. */
    private static final int MINIMUM_BLOCK_SIZE = 1;

    /**
     * Creates a stateless chroma subsampling effect.
     * See the developer guide, "Ordinary effects — ChromaSubsamplingEffect".
     */
    public ChromaSubsamplingEffect() {}

    /**
     * Replaces fine color detail with block-average colors, preserving opacity and luma up to rounding.
     * See the developer guide, "Ordinary effects — ChromaSubsamplingEffect".
     * @param input source image, left unchanged
     * @param parameters block width and height fractions, blend strength and color transition mode
     * @param context EffectContext record [random seed, elapsed time]; neither affects this effect
     * @return independent ARGB image of the same dimensions
     * @throws NullPointerException if an argument is null
     */
    @Override
    public BufferedImage apply(BufferedImage input, Parameters parameters, EffectContext context) {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(context, "context");

        BufferedImage output = ImageSupport.createARGBCopy(input);
        int width = output.getWidth();
        int height = output.getHeight();
        int blockWidth = calculateBlockSize(width, parameters.horizontalSpacingFraction());
        int blockHeight = calculateBlockSize(height, parameters.verticalSpacingFraction());

        // With one pixel per block on both axes, each pixel samples only its own color.
        if (parameters.strength() == 0 || (blockWidth == MINIMUM_BLOCK_SIZE && blockHeight == MINIMUM_BLOCK_SIZE)) {
            return output;
        }

        int[] pixels = ImageSupport.getWritableARGBPixels(output);
        BlockColorAverages grid = new BlockColorAverages(pixels, width, height, blockWidth, blockHeight);
        applyBlockColors(pixels, width, height, blockWidth, blockHeight, grid, parameters);
        return output;
    }

    /**
     * Converts a fraction of an image dimension to a whole-pixel block size.
     * See the developer guide, "Ordinary effects — ChromaSubsamplingEffect".
     * @param dimension image width or height in pixels
     * @param fraction requested block size as a fraction of that dimension [0, 1]
     * @return rounded whole-pixel block size, at least one pixel (not an artistic limit)
     */
    private static int calculateBlockSize(int dimension, double fraction) {
        return Math.max(MINIMUM_BLOCK_SIZE, (int) Math.round(dimension * fraction));
    }

    /**
     * Applies the previously calculated block colors to every visible pixel.
     * See the developer guide, "Ordinary effects — ChromaSubsamplingEffect".
     * @param pixels writable ARGB array in row order, initially containing the original colors
     * @param width image width in pixels
     * @param height image height in pixels
     * @param blockWidth nominal block width in pixels
     * @param blockHeight nominal block height in pixels
     * @param grid original area-normalized chroma differences and opacity weights
     * @param parameters blend strength and sharp or gradual color transitions
     */
    private static void applyBlockColors(int[] pixels, int width, int height, int blockWidth,
                                         int blockHeight, BlockColorAverages grid, Parameters parameters) {
        boolean interpolateColors = parameters.mode() == Mode.INTERPOLATED;
        BlockCenterSamples horizontal = new BlockCenterSamples(width, blockWidth, interpolateColors);
        BlockCenterSamples vertical = new BlockCenterSamples(height, blockHeight, interpolateColors);

        for (int y = 0; y < height; y++) {
            int topBlockRowOffset = vertical.firstBlockIndex[y] * grid.columns;
            int bottomBlockRowOffset = Math.min(vertical.firstBlockIndex[y] + 1, grid.rows - 1) * grid.columns;
            double verticalFraction = vertical.fraction[y];

            for (int x = 0; x < width; x++) {
                int pixelIndex = y * width + x;
                int pixel = pixels[pixelIndex];
                if (ARGB.getAlpha(pixel) == 0) {
                    continue;
                }

                int leftBlockColumn = horizontal.firstBlockIndex[x];
                int rightBlockColumn = Math.min(leftBlockColumn + 1, grid.columns - 1);
                double horizontalFraction = horizontal.fraction[x];

                int topLeftBlockIndex = topBlockRowOffset + leftBlockColumn;
                int topRightBlockIndex = topBlockRowOffset + rightBlockColumn;
                int bottomLeftBlockIndex = bottomBlockRowOffset + leftBlockColumn;
                int bottomRightBlockIndex = bottomBlockRowOffset + rightBlockColumn;
                pixels[pixelIndex] = blendBlockColor(pixel, grid,
                        topLeftBlockIndex, topRightBlockIndex, bottomLeftBlockIndex, bottomRightBlockIndex,
                        horizontalFraction, verticalFraction, parameters.strength());
            }
        }
    }

    /**
     * Blends a pixel's color toward the surrounding blocks' average color while keeping its luma.
     * See the developer guide, "Ordinary effects — ChromaSubsamplingEffect".
     * @param pixel original packed ARGB pixel
     * @param grid original area-normalized chroma differences and opacity weights
     * @param topLeftBlockIndex upper-left block index in the grid arrays
     * @param topRightBlockIndex upper-right block index in the grid arrays
     * @param bottomLeftBlockIndex lower-left block index in the grid arrays
     * @param bottomRightBlockIndex lower-right block index in the grid arrays
     * @param horizontalFraction distance fraction between the left and right block centers [0, 1]
     * @param verticalFraction distance fraction between the upper and lower block centers [0, 1]
     * @param strength fraction of the color difference to apply [0, 1]
     * @return new packed ARGB pixel, or the original if the sampled blocks have zero opacity weight
     */
    private static int blendBlockColor(int pixel, BlockColorAverages grid,
                                       int topLeftBlockIndex, int topRightBlockIndex,
                                       int bottomLeftBlockIndex, int bottomRightBlockIndex,
                                       double horizontalFraction, double verticalFraction, double strength) {
        double interpolatedOpacityWeight = interpolateBlockValues(grid.averageOpacity,
                topLeftBlockIndex, topRightBlockIndex, bottomLeftBlockIndex, bottomRightBlockIndex,
                horizontalFraction, verticalFraction);
        if (interpolatedOpacityWeight <= 0) {
            return pixel;
        }

        // BT.601 luma: see ColorMath for the formula and source.
        double luma = ColorMath.calculateLuma(pixel);
        double redDifference = ARGB.getRed(pixel) - luma;
        double blueDifference = ARGB.getBlue(pixel) - luma;

        // Recover straight chroma by dividing the interpolated weighted differences by
        // the interpolated opacity weight. Invisible colors cannot tint visible pixels.
        // This weight is not the output alpha; ColorMath preserves the original alpha.
        double averageRedDifference = interpolateBlockValues(grid.redDifference,
                topLeftBlockIndex, topRightBlockIndex, bottomLeftBlockIndex, bottomRightBlockIndex,
                horizontalFraction, verticalFraction) / interpolatedOpacityWeight;
        double averageBlueDifference = interpolateBlockValues(grid.blueDifference,
                topLeftBlockIndex, topRightBlockIndex, bottomLeftBlockIndex, bottomRightBlockIndex,
                horizontalFraction, verticalFraction) / interpolatedOpacityWeight;
        redDifference = InterpolationMath.interpolateLinearly(redDifference, averageRedDifference, strength);
        blueDifference = InterpolationMath.interpolateLinearly(blueDifference, averageBlueDifference, strength);

        // Preserve BT.601 luma while changing color; see ColorMath.
        return ColorMath.reconstructPixelAtLuma(pixel, luma, redDifference, blueDifference);
    }

    /**
     * Calculates a value between four block centers using their relative distances.
     * See the developer guide, "Ordinary effects — ChromaSubsamplingEffect".
     * @param values block-average values in row order
     * @param topLeftBlockIndex upper-left block index
     * @param topRightBlockIndex upper-right block index
     * @param bottomLeftBlockIndex lower-left block index
     * @param bottomRightBlockIndex lower-right block index
     * @param horizontalFraction fraction of the distance from left to right [0, 1]
     * @param verticalFraction fraction of the distance from top to bottom [0, 1]
     * @return bilinearly interpolated value, or the upper-left value when both fractions are zero
     */
    private static double interpolateBlockValues(double[] values,
                                                 int topLeftBlockIndex, int topRightBlockIndex,
                                                 int bottomLeftBlockIndex, int bottomRightBlockIndex,
                                                 double horizontalFraction, double verticalFraction) {
        // Standard bilinear interpolation: blend across each row, then blend between the rows.
        double top = (1 - horizontalFraction) * values[topLeftBlockIndex]
                + horizontalFraction * values[topRightBlockIndex];
        double bottom = (1 - horizontalFraction) * values[bottomLeftBlockIndex]
                + horizontalFraction * values[bottomRightBlockIndex];
        return (1 - verticalFraction) * top + verticalFraction * bottom;
    }

    /** Holds area-normalized opacity and opacity-weighted chroma differences for each block. */
    private static final class BlockColorAverages {
        /** Number of blocks horizontally, including the partial right edge. */
        final int columns;
        /** Number of blocks vertically, including the partial bottom edge. */
        final int rows;
        /** Area-normalized, opacity-weighted red chroma differences. */
        final double[] redDifference;
        /** Area-normalized, opacity-weighted blue chroma differences. */
        final double[] blueDifference;
        /** Opacity normalized by the actual area of each block. */
        final double[] averageOpacity;

        /**
         * Calculates all block colors before any output pixels are changed.
         * See the developer guide, "Ordinary effects — ChromaSubsamplingEffect".
         * @param pixels original packed ARGB pixels in row order
         * @param width image width in pixels
         * @param height image height in pixels
         * @param blockWidth nominal block width in pixels, at least one
         * @param blockHeight nominal block height in pixels, at least one
         * @throws ArithmeticException if the number of blocks exceeds the integer range
         */
        BlockColorAverages(int[] pixels, int width, int height, int blockWidth, int blockHeight) {
            columns = (width - 1) / blockWidth + 1;
            rows = (height - 1) / blockHeight + 1;
            int count = Math.multiplyExact(columns, rows);
            redDifference = new double[count];
            blueDifference = new double[count];
            averageOpacity = new double[count];

            for (int row = 0; row < rows; row++) {
                int startY = row * blockHeight;
                int endY = startY + Math.min(blockHeight, height - startY);
                for (int column = 0; column < columns; column++) {
                    int startX = column * blockWidth;
                    int endX = startX + Math.min(blockWidth, width - startX);
                    calculateBlockAverage(pixels, width, startX, endX, startY, endY, row * columns + column);
                }
            }
        }

        /**
         * Stores average opacity and opacity-weighted color differences for one block.
         * See the developer guide, "Ordinary effects — ChromaSubsamplingEffect".
         * @param pixels original packed ARGB pixels in row order
         * @param width image width in pixels
         * @param startX first column in the block, inclusive
         * @param endX column immediately after the block, exclusive
         * @param startY first row in the block, inclusive
         * @param endY row immediately after the block, exclusive
         * @param blockIndex destination index in the three grid arrays
         */
        private void calculateBlockAverage(int[] pixels, int width, int startX, int endX,
                                           int startY, int endY, int blockIndex) {
            double redSum = 0;
            double blueSum = 0;
            double opacitySum = 0;

            for (int y = startY; y < endY; y++) {
                for (int x = startX; x < endX; x++) {
                    int pixel = pixels[y * width + x];
                    double pixelOpacity = ARGB.getAlpha(pixel) / (double) MAX_CHANNEL_VALUE;
                    // BT.601 luma: see ColorMath for the formula and source.
                    double luma = ColorMath.calculateLuma(pixel);
                    opacitySum += pixelOpacity;
                    redSum += pixelOpacity * (ARGB.getRed(pixel) - luma);
                    blueSum += pixelOpacity * (ARGB.getBlue(pixel) - luma);
                }
            }

            // Divide by the actual block area, including smaller edge blocks. Store the
            // opacity-weighted colors and opacity separately so later interpolation respects both.
            double area = (double) (endX - startX) * (endY - startY);
            redDifference[blockIndex] = redSum / area;
            blueDifference[blockIndex] = blueSum / area;
            averageOpacity[blockIndex] = opacitySum / area;
        }
    }

    /**
     * Stores the first contributing block index and distance fraction for each pixel
     * along one axis. Sharp mode uses the containing block and a zero fraction.
     */
    private static final class BlockCenterSamples {
        /** First contributing block for each pixel along the axis. */
        final int[] firstBlockIndex;
        /** Interpolation weight toward the next block center; zero for sharp mode. */
        final double[] fraction;

        /**
         * Precalculates which block colors contribute at each pixel position on an axis.
         * See the developer guide, "Ordinary effects — ChromaSubsamplingEffect".
         * @param length image width or height in pixels
         * @param spacing nominal block size along that axis, at least one pixel
         * @param interpolateColors whether to blend between centers rather than use one block
         */
        BlockCenterSamples(int length, int spacing, boolean interpolateColors) {
            firstBlockIndex = new int[length];
            fraction = new double[length];
            int blockCount = (length - 1) / spacing + 1;

            for (int position = 0; position < length; position++) {
                int block = position / spacing;
                if (!interpolateColors) {
                    firstBlockIndex[position] = block;
                    continue;
                }

                // Find the block center immediately before this position. At the outer
                // edges, reuse the nearest block color rather than extrapolate beyond the image.
                int firstBlock = block;
                if (position < calculateBlockCenter(block, spacing, length)) {
                    firstBlock = Math.max(0, block - 1);
                }
                firstBlockIndex[position] = firstBlock;

                if (firstBlock + 1 < blockCount) {
                    double start = calculateBlockCenter(firstBlock, spacing, length);
                    double end = calculateBlockCenter(firstBlock + 1, spacing, length);
                    // Clamping handles positions before the first center without extrapolation.
                    fraction[position] = Math.clamp((position - start) / (end - start), 0, 1);
                }
            }
        }

        /**
         * Finds the midpoint of the actual pixels in a block along one axis.
         * See the developer guide, "Ordinary effects — ChromaSubsamplingEffect".
         * @param block zero-based block index
         * @param spacing nominal block size in pixels
         * @param length full image dimension in pixels
         * @return midpoint in pixel-index coordinates, accounting for a smaller final block
         */
        private static double calculateBlockCenter(int block, int spacing, int length) {
            int start = block * spacing;
            int actualSize = Math.min(spacing, length - start);
            // Use the actual midpoint, including when the last block is smaller than spacing.
            return start + (actualSize - 1) / 2.0;
        }
    }

    /** Determines how the average block colors are applied. */
    public enum Mode {
        /** Uses the average of the containing block. */
        SHARP,
        /** Blends averages between neighboring block centers. */
        INTERPOLATED
    }

    /**
     * Settings for reducing color detail on an image-aligned grid.
     * @param horizontalSpacingFraction block width as a fraction of image width [0, 1]; zero means one pixel
     * @param verticalSpacingFraction block height as a fraction of image height [0, 1]; zero means one pixel
     * @param strength fraction of the difference between original and averaged color to apply [0, 1]
     * @param mode sharp block boundaries or gradual transitions between centers
     */
    public record Parameters(
            @ParameterInfo(description = "Horizontal chroma block size; zero disables the axis.",
                    unit = "fraction of image width",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = ChromaSubsamplingThresholds.class,
                    artisticRange = "activeSpacingFraction",
                    artisticNote = "Range applies to active axis only; zero disables it.")
            double horizontalSpacingFraction,
            @ParameterInfo(description = "Vertical chroma block size; zero disables the axis.",
                    unit = "fraction of image height",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = ChromaSubsamplingThresholds.class,
                    artisticRange = "activeSpacingFraction",
                    artisticNote = "Range applies to active axis only; zero disables it.")
            double verticalSpacingFraction,
            @ParameterInfo(description = "Blend toward block-average chroma.",
                    unit = "fraction",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = ChromaSubsamplingThresholds.class,
                    artisticRange = "strength")
            double strength,
            @ParameterInfo(description = "Choose sharp blocks or interpolated transitions.")
            Mode mode) {
        /**
         * Validates the technical limits of the requested settings.
         * See the developer guide, "Ordinary effects — ChromaSubsamplingEffect".
         * @throws IllegalArgumentException if a fraction is not finite or outside [0, 1]
         * @throws NullPointerException if mode is null
         */
        public Parameters {
            ParameterValidation.validateNormalizedValue(horizontalSpacingFraction, "horizontalSpacingFraction");
            ParameterValidation.validateNormalizedValue(verticalSpacingFraction, "verticalSpacingFraction");
            ParameterValidation.validateNormalizedValue(strength, "strength");
            Objects.requireNonNull(mode, "mode");
        }
    }
}
