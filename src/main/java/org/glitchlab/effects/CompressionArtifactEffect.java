package org.glitchlab.effects;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.internal.ARGB;
import org.glitchlab.internal.ColorMath;
import org.glitchlab.internal.ImageSupport;
import org.glitchlab.internal.ParameterValidation;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.thresholds.CompressionArtifactThresholds;
import org.glitchlab.internal.PixelCoordinates;

import java.awt.image.BufferedImage;
import java.util.Objects;

// Java packed ARGB representation: ColorModel.getRGBdefault(); see ARGB.
import static org.glitchlab.internal.ARGB.MAX_CHANNEL_VALUE;
// ITU-R BT.601 coefficients, defined and attributed in ColorMath.

/** Simulates lossy JPEG-like compression by removing detail from square image blocks.
 * Does not encode a JPEG file or simulate compression between video frames. */
public final class CompressionArtifactEffect implements FrameEffect<CompressionArtifactEffect.Parameters> {
    /** Glitch Lab's processing cap on square block width and height, in pixels.
     * Larger requested blocks stop scaling at this size; this is not a JPEG requirement. */
    public static final int MAX_BLOCK_SIZE = 64;
    // A one-sample transform has no spatial detail to remove; retain the existing minimum.
    /** Smallest block dimension containing spatial detail. */
    private static final int MIN_TRANSFORM_BLOCK_SIZE = 2;

    // Existing artistic settings; the reasons for these exact values are undocumented.
    /** Existing artistic scale relating severity to coefficient rounding. */
    private static final double QUANTIZATION_SCALE = 30;
    /** Relative rounding step for chroma coefficients. */
    private static final double CHROMA_STEP_MULTIPLIER = 1.6;
    // Avoid division by zero or extremely small quantization steps; original limit retained.
    /** Positive numerical floor on the rounding step. */
    private static final double MIN_QUANTIZATION_STEP = 1e-9;

    // ITU-T T.81 (JPEG), Annex K, Table K.1: https://www.w3.org/Graphics/JPEG/itu-t81
    // Larger entries cause stronger rounding of the corresponding cosine coefficients.
    /** Reference luminance quantization weights from ITU-T T.81 Annex K, Table K.1. */
    private static final int[][] JPEG_LUMA_QUANTIZATION_WEIGHTS = {
            {16, 11, 10, 16, 24, 40, 51, 61},
            {12, 12, 14, 19, 26, 58, 60, 55},
            {14, 13, 16, 24, 40, 57, 69, 56},
            {14, 17, 22, 29, 51, 87, 80, 62},
            {18, 22, 37, 56, 68, 109, 103, 77},
            {24, 35, 55, 64, 81, 104, 113, 92},
            {49, 64, 78, 87, 103, 121, 120, 101},
            {72, 92, 95, 98, 112, 100, 103, 99}
    };
    /** Native dimension of the reference JPEG quantization table. */
    private static final int JPEG_BLOCK_SIZE = JPEG_LUMA_QUANTIZATION_WEIGHTS.length;
    // The midpoint of the 256 possible 8-bit values, as used by JPEG (T.81, Annex A).
    /** Offset centering 8-bit luma before the cosine transform. */
    private static final int LUMA_MIDPOINT = (MAX_CHANNEL_VALUE + 1) / 2;

    // BT.601 luma and color-difference equations; see ColorMath and
    // https://registry.khronos.org/DataFormat/specs/1.4/dataformat.1.4.inline.html (15.1.2).
    /** BT.601 denominator for converting blue-minus-luma to chroma. */
    private static final double BLUE_DIFFERENCE_DIVISOR = 1.772;
    /** BT.601 denominator for converting red-minus-luma to chroma. */
    private static final double RED_DIFFERENCE_DIVISOR = 1.402;

    /**
     * Creates a stateless compression artifact effect.
     * See the developer guide, "Ordinary effects — CompressionArtifactEffect".
     */
    public CompressionArtifactEffect() {}

    /**
     * Applies block compression to the image, preserving opacity and hidden RGB values.
     * See the developer guide, "Ordinary effects — CompressionArtifactEffect".
     * @param input image to process; remains unchanged
     * @param parameters block size, severity and choice of color components to compress
     * @param context EffectContext record [random seed, elapsed time]; neither affects this effect
     * @return independent ARGB image with the same dimensions as input
     * @throws NullPointerException if any argument is null
     */
    @Override
    public BufferedImage apply(BufferedImage input, Parameters parameters, EffectContext context) {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(context, "context");
        BufferedImage output = ImageSupport.createARGBCopy(input);
        int width = output.getWidth();
        int height = output.getHeight();
        // Round the requested fraction to pixels and cap the cost of the square transform.
        int blockSize = Math.min(MAX_BLOCK_SIZE,
                (int) Math.round(Math.min(width, height) * parameters.blockSizeFraction()));
        // A small nonzero fraction may round to zero or one pixel and have no effect.
        if (blockSize < MIN_TRANSFORM_BLOCK_SIZE || parameters.severity() == 0) {
            return output;
        }

        compressImageBlocks(ImageSupport.getWritableARGBPixels(output), width, height, blockSize, parameters);
        return output;
    }

    /**
     * Processes disjoint blocks in row order, reusing temporary arrays for each block.
     * See the developer guide, "Ordinary effects — CompressionArtifactEffect".
     * @param pixels writable ARGB pixels of the output image
     * @param width image width in pixels
     * @param height image height in pixels
     * @param blockSize square block width in pixels, at least two
     * @param parameters compression settings
     */
    private static void compressImageBlocks(int[] pixels, int width, int height, int blockSize,
                                            Parameters parameters) {
        boolean compressColor = parameters.mode() == Mode.FULL_COLOR;
        BlockTransform transform = new BlockTransform(blockSize, parameters.severity());
        double[][] luma = new double[blockSize][blockSize];
        double[][] blueDifference = new double[blockSize][blockSize];
        double[][] redDifference = new double[blockSize][blockSize];

        for (int blockY = 0; blockY < height; blockY += blockSize) {
            for (int blockX = 0; blockX < width; blockX += blockSize) {
                if (!prepareBlockColorComponents(pixels, width, height, blockX, blockY,
                        luma, blueDifference, redDifference)) {
                    continue;
                }
                transform.roundCosineCoefficients(luma, false);
                if (compressColor) {
                    transform.roundCosineCoefficients(blueDifference, true);
                    transform.roundCosineCoefficients(redDifference, true);
                }
                writeCompressedBlock(pixels, width, height, blockX, blockY,
                        luma, blueDifference, redDifference, compressColor);
            }
        }
    }

    /**
     * Prepares centered luma and scaled color differences for the transform.
     * Repeats the nearest edge pixel to fill a partial square block without
     * introducing an artificial boundary against zero-valued padding.
     * Replaces fully transparent samples with opacity-weighted component means.
     * See the developer guide, "Ordinary effects — CompressionArtifactEffect".
     * @param pixels image's packed ARGB values
     * @param width image width
     * @param height image height
     * @param blockX nonnegative left edge of block, in pixels
     * @param blockY nonnegative top edge of block, in pixels
     * @param luma output array for luma centered around zero
     * @param blueDifference output array for scaled blue differences from luma
     * @param redDifference output array for scaled red differences from luma
     * @return false if the block is entirely transparent; true otherwise
     */
    private static boolean prepareBlockColorComponents(int[] pixels, int width, int height, int blockX, int blockY,
                                                       double[][] luma, double[][] blueDifference, double[][] redDifference) {
        int blockSize = luma.length;
        double totalOpacity = 0;
        double weightedLuma = 0;
        double weightedBlueDifference = 0;
        double weightedRedDifference = 0;
        for (int y = 0; y < blockSize; y++) {
            for (int x = 0; x < blockSize; x++) {
                int pixel = PixelCoordinates.getPixelAtClampedCoordinates(pixels, width, height, blockX + x, blockY + y);
                int alpha = ARGB.getAlpha(pixel);
                double red = ARGB.getRed(pixel);
                double blue = ARGB.getBlue(pixel);

                // BT.601 separates luma from color so either can be compressed independently.
                // JPEG centers luma around zero before its cosine transform (T.81, Annex A).
                double encodedLuma = ColorMath.calculateLuma(pixel);
                luma[y][x] = encodedLuma - LUMA_MIDPOINT;
                blueDifference[y][x] = (blue - encodedLuma) / BLUE_DIFFERENCE_DIVISOR;
                redDifference[y][x] = (red - encodedLuma) / RED_DIFFERENCE_DIVISOR;

                totalOpacity += alpha;
                weightedLuma += alpha * luma[y][x];
                weightedBlueDifference += alpha * blueDifference[y][x];
                weightedRedDifference += alpha * redDifference[y][x];
            }
        }
        if (totalOpacity == 0) {
            return false;
        }

        // Invisible colors must not influence visible pixels during compression.
        // Fill transparent samples with the opacity-weighted mean of visible samples.
        for (int y = 0; y < blockSize; y++) {
            for (int x = 0; x < blockSize; x++) {
                int pixel = PixelCoordinates.getPixelAtClampedCoordinates(pixels, width, height, blockX + x, blockY + y);
                if (ARGB.getAlpha(pixel) == 0) {
                    luma[y][x] = weightedLuma / totalOpacity;
                    blueDifference[y][x] = weightedBlueDifference / totalOpacity;
                    redDifference[y][x] = weightedRedDifference / totalOpacity;
                }
            }
        }
        return true;
    }

    /**
     * Converts compressed block values back to RGB and writes only visible pixels inside the image.
     * See the developer guide, "Ordinary effects — CompressionArtifactEffect".
     * @param pixels writable image pixels
     * @param width image width
     * @param height image height
     * @param blockX nonnegative left edge of block, in pixels
     * @param blockY nonnegative top edge of block, in pixels
     * @param luma compressed centered luma values
     * @param blueDifference scaled blue differences from luma
     * @param redDifference scaled red differences from luma
     * @param compressColor true if color differences were also compressed
     */
    private static void writeCompressedBlock(int[] pixels, int width, int height, int blockX, int blockY,
                                             double[][] luma, double[][] blueDifference,
                                             double[][] redDifference, boolean compressColor) {
        int blockSize = luma.length;
        for (int y = 0; y < blockSize && blockY + y < height; y++) {
            for (int x = 0; x < blockSize && blockX + x < width; x++) {
                int pixelIndex = (blockY + y) * width + blockX + x;
                int alpha = ARGB.getAlpha(pixels[pixelIndex]);
                if (alpha == 0) {
                    continue;
                }
                pixels[pixelIndex] = packCompressedPixel(alpha, luma[y][x], blueDifference[y][x],
                        redDifference[y][x], compressColor);
            }
        }
    }

    /**
     * Calculates RGB values from compressed luma and color differences, retaining opacity.
     * See the developer guide, "Ordinary effects — CompressionArtifactEffect".
     * @param alpha original opacity in [0, 255]
     * @param centeredLuma compressed luma minus the midpoint
     * @param blueDifference scaled blue difference from luma
     * @param redDifference scaled red difference from luma
     * @param compressColor true to clip RGB separately; false to preserve color direction
     * @return packed ARGB pixel
     */
    private static int packCompressedPixel(int alpha, double centeredLuma, double blueDifference,
                                           double redDifference, boolean compressColor) {
        double encodedLuma = Math.clamp(centeredLuma + LUMA_MIDPOINT, 0, MAX_CHANNEL_VALUE);
        // Reverse the BT.601 color-difference formulas; solve the luma equation for green.
        double redChannelDifference = RED_DIFFERENCE_DIVISOR * redDifference;
        double blueChannelDifference = BLUE_DIFFERENCE_DIVISOR * blueDifference;
        if (!compressColor) {
            // Luma-only mode uses the common gamut multiplier, not independent clipping.
            return ColorMath.reconstructPixelAtLuma(ARGB.packPixel(alpha, 0, 0, 0), encodedLuma,
                    redChannelDifference, blueChannelDifference);
        }
        double greenChannelDifference = ColorMath.calculateGreenDifference(redChannelDifference, blueChannelDifference);
        // Full-color mode clips channels independently, which can change luma.
        // Integer RGB rounding can also change luma slightly in either mode.
        return ARGB.packPixel(alpha, ColorMath.roundToChannelValue(encodedLuma + redChannelDifference),
                ColorMath.roundToChannelValue(encodedLuma + greenChannelDifference),
                ColorMath.roundToChannelValue(encodedLuma + blueChannelDifference));
    }

    /**
     * Reusable workspace for the discrete cosine transform (DCT) of one square block.
     * The DCT represents pixel values as a weighted sum of cosine patterns. Rounding those
     * weights removes detail; adding the remaining patterns back produces compression artifacts.
     * Source: Ahmed, Natarajan and Rao, "Discrete Cosine Transform" (1974),
     * https://doi.org/10.1109/T-C.1974.223784. See developer guide for derivation.
     */
    private static final class BlockTransform {
        // DCT-II formula (Ahmed, Natarajan and Rao, 1974): constant pattern and
        // oscillating patterns have different normalization factors; sample at pixel centers.
        /** DCT-II normalization numerator for the constant pattern. */
        private static final double CONSTANT_PATTERN_NORMALIZATION = 1.0;
        /** DCT-II normalization numerator for nonzero frequencies. */
        private static final double OSCILLATING_PATTERN_NORMALIZATION = 2.0;
        /** Pixel-center offset used in evaluating the DCT-II basis. */
        private static final double SAMPLE_CENTER_OFFSET = 0.5;
        /** Width and height of the square transform. */

        private final int blockSize;
        // Array indices: frequency of a cosine pattern, then sample position.
        /** Forward basis indexed by frequency and sample position. */
        private final double[][] cosinePatterns;
        // Sample position, then frequency: contiguous access during inverse reconstruction.
        /** Transposed basis for contiguous inverse-reconstruction access. */
        private final double[][] transposedCosinePatterns;
        // Horizontal frequency, then original image row.
        /** Intermediate transform indexed by horizontal frequency and source row. */
        private final double[][] horizontalCoefficients;
        // Reconstructed image row, then horizontal frequency.
        /** Intermediate reconstruction indexed by image row and horizontal frequency. */
        private final double[][] restoredColumns;
        // Vertical frequency, then horizontal frequency (matching the JPEG table orientation).
        /** Rounding intervals indexed by vertical and horizontal frequency. */
        private final double[][] quantizationSteps;
        // Rounded vertical coefficients for the current horizontal frequency.
        /** Rounded vertical coefficients for the current horizontal frequency. */
        private final double[] verticalCoefficients;
        // Only the prefix specified by each returned count contains current nonzero indices.
        /** Nonzero vertical frequencies for the current horizontal frequency; only the counted prefix is valid. */
        private final int[] nonzeroVerticalFrequencies;
        /** Indices of horizontal frequencies with nonzero rounded coefficients; only the current counted prefix is valid. */
        private final int[] nonzeroHorizontalFrequencies;

        /**
         * Allocates reusable arrays and calculates cosine patterns and rounding intervals.
         * See the developer guide, "Ordinary effects — CompressionArtifactEffect".
         * @param blockSize square transform size, in pixels
         * @param severity normalized compression strength in [0, 1]
         */
        private BlockTransform(int blockSize, double severity) {
            this.blockSize = blockSize;
            cosinePatterns = new double[blockSize][blockSize];
            transposedCosinePatterns = new double[blockSize][blockSize];
            horizontalCoefficients = new double[blockSize][blockSize];
            restoredColumns = new double[blockSize][blockSize];
            quantizationSteps = new double[blockSize][blockSize];
            verticalCoefficients = new double[blockSize];
            nonzeroVerticalFrequencies = new int[blockSize];
            nonzeroHorizontalFrequencies = new int[blockSize];
            prepareCosinePatternsAndSteps(severity);
        }

        /**
         * Precomputes the cosine values and coefficient rounding intervals used by every block.
         * See the developer guide, "Ordinary effects — CompressionArtifactEffect".
         * @param severity normalized compression strength in [0, 1]
         */
        private void prepareCosinePatternsAndSteps(double severity) {
            for (int frequency = 0; frequency < blockSize; frequency++) {
                for (int position = 0; position < blockSize; position++) {
                    // Orthonormal DCT-II (Ahmed, Natarajan and Rao, 1974).
                    // The zero-frequency pattern is constant; the others oscillate. The square-root
                    // factor gives every pattern unit length, making the transpose its inverse.
                    double normalizationNumerator = OSCILLATING_PATTERN_NORMALIZATION;
                    if (frequency == 0) {
                        normalizationNumerator = CONSTANT_PATTERN_NORMALIZATION;
                    }
                    cosinePatterns[frequency][position] = StrictMath.sqrt(normalizationNumerator / blockSize)
                            * StrictMath.cos(Math.PI * (position + SAMPLE_CENTER_OFFSET) * frequency / blockSize);
                    transposedCosinePatterns[position][frequency] = cosinePatterns[frequency][position];
                }
            }
            // Both quantization indices are frequencies, not sample positions.
            // JPEG T.81 Annex K, Table K.1. Extend by repeating the last table row/column;
            // extension and scaling by block size and severity are Glitch Lab's own model.
            for (int verticalFrequency = 0; verticalFrequency < blockSize; verticalFrequency++) {
                for (int horizontalFrequency = 0; horizontalFrequency < blockSize; horizontalFrequency++) {
                    quantizationSteps[verticalFrequency][horizontalFrequency] = Math.max(MIN_QUANTIZATION_STEP,
                            QUANTIZATION_SCALE * severity * (blockSize / (double) JPEG_BLOCK_SIZE)
                                    * JPEG_LUMA_QUANTIZATION_WEIGHTS[Math.min(verticalFrequency, JPEG_BLOCK_SIZE - 1)]
                                            [Math.min(horizontalFrequency, JPEG_BLOCK_SIZE - 1)]);
                }
            }
        }

        /**
         * Transforms a block into cosine weights, rounds them, and converts back to pixel values.
         * See the developer guide, "Ordinary effects — CompressionArtifactEffect".
         * @param samples square array of luma or color differences; overwritten with compressed values
         * @param chroma true to use the stronger rounding intervals for color differences
         */
        private void roundCosineCoefficients(double[][] samples, boolean chroma) {
            calculateHorizontalCoefficients(samples);
            int nonzeroHorizontalCount = roundAndRestoreNonzeroFrequencyColumns(chroma);
            restorePixelValues(samples, nonzeroHorizontalCount);
        }

        /**
         * Calculates how strongly each horizontal cosine pattern occurs in each image row.
         * See the developer guide, "Ordinary effects — CompressionArtifactEffect".
         * @param samples square array of uncompressed component values
         */
        private void calculateHorizontalCoefficients(double[][] samples) {
            // Separable DCT (Ahmed, Natarajan and Rao): transform rows, then columns.
            // Store by frequency first so the next pass reads a contiguous array.
            for (int frequency = 0; frequency < blockSize; frequency++) {
                for (int y = 0; y < blockSize; y++) {
                    horizontalCoefficients[frequency][y] = calculateDotProduct(samples[y], cosinePatterns[frequency]);
                }
            }
        }

        /**
         * Calculates and rounds vertical cosine weights, then restores their column values.
         * See the developer guide, "Ordinary effects — CompressionArtifactEffect".
         * @param chroma true to use larger rounding intervals for color differences
         * @return number of horizontal frequencies with at least one nonzero rounded weight
         */
        private int roundAndRestoreNonzeroFrequencyColumns(boolean chroma) {
            int nonzeroHorizontalCount = 0;
            for (int horizontalFrequency = 0; horizontalFrequency < blockSize; horizontalFrequency++) {
                int nonzeroVerticalCount = calculateRoundedVerticalCoefficients(horizontalFrequency, chroma);
                if (nonzeroVerticalCount == 0) {
                    continue;
                }
                nonzeroHorizontalFrequencies[nonzeroHorizontalCount++] = horizontalFrequency;
                // Inverse orthonormal DCT: multiply by the transposed cosine matrix.
                for (int y = 0; y < blockSize; y++) {
                    restoredColumns[y][horizontalFrequency] = calculateSelectedDotProduct(verticalCoefficients,
                            transposedCosinePatterns[y], nonzeroVerticalFrequencies, nonzeroVerticalCount);
                }
            }
            return nonzeroHorizontalCount;
        }

        /**
         * Rounds the vertical cosine weights to multiples of their quantization steps.
         * See the developer guide, "Ordinary effects — CompressionArtifactEffect".
         * @param horizontalFrequency horizontal cosine pattern being processed
         * @param chroma true for stronger color rounding
         * @return number of nonzero rounded vertical weights
         */
        private int calculateRoundedVerticalCoefficients(int horizontalFrequency, boolean chroma) {
            double stepMultiplier = 1;
            if (chroma) {
                stepMultiplier = CHROMA_STEP_MULTIPLIER;
            }
            int nonzeroVerticalCount = 0;
            for (int verticalFrequency = 0; verticalFrequency < blockSize; verticalFrequency++) {
                // Forward DCT (Ahmed, Natarajan and Rao, 1974), followed by JPEG-style
                // quantization: round to the nearest multiple of the interval. Small weights become zero.
                double coefficient = calculateDotProduct(horizontalCoefficients[horizontalFrequency],
                        cosinePatterns[verticalFrequency]);
                double step = quantizationSteps[verticalFrequency][horizontalFrequency] * stepMultiplier;
                double roundedCoefficient = Math.round(coefficient / step) * step;
                verticalCoefficients[verticalFrequency] = roundedCoefficient;
                if (roundedCoefficient != 0) {
                    nonzeroVerticalFrequencies[nonzeroVerticalCount++] = verticalFrequency;
                }
            }
            return nonzeroVerticalCount;
        }

        /**
         * Adds the remaining horizontal cosine patterns to produce compressed pixel values.
         * See the developer guide, "Ordinary effects — CompressionArtifactEffect".
         * @param samples destination square array of compressed values
         * @param nonzeroHorizontalCount number of horizontal frequencies with nonzero weights
         */
        private void restorePixelValues(double[][] samples, int nonzeroHorizontalCount) {
            // Final inverse DCT pass (Ahmed, Natarajan and Rao, 1974).
            for (int y = 0; y < blockSize; y++) {
                for (int x = 0; x < blockSize; x++) {
                    samples[y][x] = calculateSelectedDotProduct(restoredColumns[y], transposedCosinePatterns[x],
                            nonzeroHorizontalFrequencies, nonzeroHorizontalCount);
                }
            }
        }

        /**
         * Multiplies corresponding array entries and adds their products (a dot product).
         * See the developer guide, "Ordinary effects — CompressionArtifactEffect".
         * @param values first array
         * @param weights second array of equal length
         * @return sum of pairwise products
         */
        private static double calculateDotProduct(double[] values, double[] weights) {
            double sum = 0;
            for (int i = 0; i < values.length; i++) {
                sum += values[i] * weights[i];
            }
            return sum;
        }

        /**
         * Multiplies and sums corresponding entries (a dot product) only at selected positions.
         * See the developer guide, "Ordinary effects — CompressionArtifactEffect".
         * @param values first array
         * @param weights second array of equal length
         * @param indices positions of nonzero terms, in increasing order
         * @param count number of valid positions in indices
         * @return sum of the selected pairwise products
         */
        private static double calculateSelectedDotProduct(double[] values, double[] weights, int[] indices, int count) {
            if (count == values.length) {
                return calculateDotProduct(values, weights);
            }
            // Skipping zero transform coefficients saves work without removing any contribution.
            // Preserving frequency order retains the
            // original floating-point addition order for the nonzero terms.
            double sum = 0;
            for (int i = 0; i < count; i++) {
                int index = indices[i];
                sum += values[index] * weights[index];
            }
            return sum;
        }
    }

    /** Specifies whether compression affects luma only or luma and color differences. */
    public enum Mode {
        /** Process luma and chroma. */
        FULL_COLOR,
        /** Process luma without independently quantizing chroma. */
        LUMA_ONLY
    }

    /**
     * Immutable settings for block compression.
     * @param blockSizeFraction requested square block width as a fraction of the shorter image
     *                          dimension [0, 1], rounded to pixels and capped at MAX_BLOCK_SIZE
     * @param severity project-specific compression strength [0, 1], not JPEG quality; zero is unchanged
     * @param mode choice of color components to compress
     */
    public record Parameters(
            @ParameterInfo(description = "Nominal square block side.",
                    technicalNote = "Rendering caps the actual block side at " + MAX_BLOCK_SIZE + " pixels.",
                    unit = "fraction of shorter image dimension",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = CompressionArtifactThresholds.class,
                    artisticRange = "blockSizeFraction")
            double blockSizeFraction,
            @ParameterInfo(description = "Intensity of simulated compression damage.",
                    unit = "fraction",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = CompressionArtifactThresholds.class,
                    artisticRange = "severity")
            double severity,
            @ParameterInfo(description = "Color components affected by the simulation.")
            Mode mode) {
        /**
         * Validates compression settings.
         * See the developer guide, "Ordinary effects — CompressionArtifactEffect".
         * @throws IllegalArgumentException if either fraction is outside [0, 1] or not finite
         * @throws NullPointerException if mode is null
         */
        public Parameters {
            ParameterValidation.validateNormalizedValue(blockSizeFraction, "blockSizeFraction");
            ParameterValidation.validateNormalizedValue(severity, "severity");
            Objects.requireNonNull(mode, "mode");
        }
    }
}
