package org.glitchlab.effects;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.internal.ARGB;
import org.glitchlab.internal.ImageSupport;
import org.glitchlab.internal.ParameterValidation;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.thresholds.BlockCorruptionThresholds;
import org.glitchlab.internal.PixelCoordinates;
import org.glitchlab.internal.ProceduralRandom;

import java.awt.image.BufferedImage;
import java.util.Objects;

/** Copies sharp-edged image fragments from incorrect locations, optionally repeating them or swapping their colors. */
public final class BlockCorruptionEffect implements FrameEffect<BlockCorruptionEffect.Parameters> {
    // Random property identifiers used by ProceduralRandom (Stafford Mix13; see that class).
    // Preserve these addresses so existing seeds generate the same pattern.
    /** Seeded property address for selecting a block. */
    private static final int ACTIVATION_PROPERTY = 0;
    /** Seeded address for horizontal source displacement. */
    private static final int HORIZONTAL_SHIFT_PROPERTY = 1;
    /** Seeded address for vertical source displacement. */
    private static final int VERTICAL_SHIFT_PROPERTY = 2;
    /** Seeded property address for its channel permutation. */
    private static final int COLOR_ROTATION_PROPERTY = 3;
    /** Seeded address for the per-block corruption mode. */
    private static final int MIXED_MODE_PROPERTY = 10;
    // Use different random addresses for the fixed displacement and its time-varying multiplier.
    // Changing this offset changes the seeded motion pattern.
    /** Separates the animated multiplier addresses from fixed displacement addresses. */
    private static final int TIME_VARYING_PROPERTY_OFFSET = 20;

    // Existing artistic choices: the shift fluctuates between 80% and 100% of its
    // seeded displacement, with two new random control values per second.
    // The original rationale for these exact settings is undocumented.
    /** Rate of the displacement multiplier control samples. */
    private static final double SHIFT_VARIATION_HZ = 2;
    /** Lower endpoint of time-varying displacement multipliers. */
    private static final double MINIMUM_SHIFT_MULTIPLIER = .8;
    /** Width of the multiplier interval above its minimum. */
    private static final double SHIFT_VARIATION_RANGE = .2;

    // The original order matters for reproducibility when selecting a random mode.
    /** Ordered concrete modes used by seeded mixed-mode selection. */
    private static final Mode[] MIXED_MODES = {
            Mode.DISPLACEMENT, Mode.REPETITION, Mode.COLOR_CORRUPTION
    };
    /** Probability of selecting the first non-identity channel rotation. */
    private static final double FIRST_COLOR_ROTATION_PROBABILITY = .5;

    /**
     * Creates a stateless block corruption effect.
     * See the developer guide, "Ordinary effects — BlockCorruptionEffect".
     */
    public BlockCorruptionEffect() {}

    /**
     * Copies selected blocks from the original image into a new image. Activation and
     * color choices remain fixed for a seed; source positions may fluctuate over time.
     * Repetition uses one activation decision per pair when a common source is possible;
     * otherwise each block has its own decision.
     *
     * See the developer guide, "Ordinary effects — BlockCorruptionEffect".
     * @param input original image, left unchanged
     * @param parameters block size, activation probability, maximum shift and corruption mode
     * @param context EffectContext record [random seed, elapsed time]
     * @return independent ARGB image of the same dimensions
     * @throws NullPointerException if an argument is null
     * @throws IllegalArgumentException if elapsed time exceeds ProceduralRandom's supported range
     */
    @Override
    public BufferedImage apply(BufferedImage input, Parameters parameters, EffectContext context) {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(context, "context");

        BufferedImage output = ImageSupport.createARGBCopy(input);
        if (parameters.blockActivationProbability() == 0) {
            return output;
        }

        int width = output.getWidth();
        int height = output.getHeight();
        int blockSize = Math.max(1, (int) Math.round(height * parameters.blockSizeFraction()));
        // Round down so no whole-pixel displacement can exceed the requested fraction.
        int maxHorizontalShift = (int) Math.floor(width * parameters.maxShiftFraction());
        int maxVerticalShift = (int) Math.floor(height * parameters.maxShiftFraction());

        int[] destination = ImageSupport.getWritableARGBPixels(output);
        // Always read from the original pixels, never from fragments already copied.
        FramePixels frame = new FramePixels(destination.clone(), destination, width, height);
        corruptBlockPairs(frame, blockSize, maxHorizontalShift, maxVerticalShift, parameters, context);
        return output;
    }

    /**
     * Divides the image into a grid of square blocks and visits each row from left to right.
     * Groups each block with the block immediately to its right, then moves to the next unused block.
     * Destination pairs never overlap or cross rows. Repetition mode can copy from the same source
     * origin into both blocks, using only the required width for a partial second block.
     * Blocks at the right and bottom edges may be smaller; an unpaired final block is processed alone.
     *
     * See the developer guide, "Ordinary effects — BlockCorruptionEffect".
     * @param frame original and writable pixels and image dimensions
     * @param blockSize nominal square side in pixels
     * @param maxHorizontalShift maximum allowed horizontal displacement in pixels
     * @param maxVerticalShift maximum allowed vertical displacement in pixels
     * @param parameters effect settings
     * @param context EffectContext record [random seed, elapsed time]
     */
    private static void corruptBlockPairs(FramePixels frame, int blockSize, int maxHorizontalShift,
                                          int maxVerticalShift, Parameters parameters, EffectContext context) {
        for (int y = 0; y < frame.height(); ) {
            int blockHeight = Math.min(blockSize, frame.height() - y);

            for (int x = 0; x < frame.width(); ) {
                int firstWidth = Math.min(blockSize, frame.width() - x);
                int secondX = x + firstWidth;
                int secondWidth = Math.min(blockSize, frame.width() - secondX);

                Block first = new Block(x, y, firstWidth, blockHeight);
                Block second = new Block(secondX, y, secondWidth, blockHeight);
                corruptBlockPair(frame, first, second, maxHorizontalShift, maxVerticalShift, parameters, context);
                x = secondX + secondWidth;
            }
            y += blockHeight;
        }
    }

    /**
     * Applies one corruption mode to a pair. If repetition cannot satisfy both blocks' displacement
     * limits, uses the ordinary per-block displacement and activation rules instead.
     * An absent second block has width zero and is not processed.
     *
     * See the developer guide, "Ordinary effects — BlockCorruptionEffect".
     * @param frame original and writable pixels and image dimensions
     * @param first first destination block
     * @param second adjacent destination block, possibly empty
     * @param maxHorizontalShift maximum allowed horizontal displacement in pixels
     * @param maxVerticalShift maximum allowed vertical displacement in pixels
     * @param parameters effect settings
     * @param context EffectContext record [random seed, elapsed time]
     */
    private static void corruptBlockPair(FramePixels frame, Block first, Block second,
                                         int maxHorizontalShift, int maxVerticalShift,
                                         Parameters parameters, EffectContext context) {
        long pairId = PixelCoordinates.packCoordinates(first.x(), first.y());
        Mode mode = selectPairMode(parameters.mode(), context.seed(), pairId);

        if (mode == Mode.REPETITION && second.width() > 0) {
            // Intersect the permitted source-column intervals of both blocks with the image bounds.
            // The right block supplies the stricter lower limit and the left block the stricter
            // upper limit. The first block is at least as wide as the second, so fitting it
            // also ensures that the second copy fits. An empty intersection rules out repetition.
            int earliestSourceX = Math.max(0, second.x() - maxHorizontalShift);
            int latestSourceX = (int) Math.min(frame.width() - first.width(),
                    (long) first.x() + maxHorizontalShift);

            if (earliestSourceX <= latestSourceX) {
                repeatBlockPair(frame, first, second, earliestSourceX, latestSourceX,
                        maxHorizontalShift, maxVerticalShift, parameters.blockActivationProbability(), context, pairId);
                return;
            }
        }

        corruptSingleBlock(frame, first, maxHorizontalShift, maxVerticalShift,
                parameters.blockActivationProbability(), mode, context);
        if (second.width() > 0) {
            corruptSingleBlock(frame, second, maxHorizontalShift, maxVerticalShift,
                    parameters.blockActivationProbability(), mode, context);
        }
    }

    /**
     * Selects one of the three concrete corruption modes for a horizontal pair in mixed mode.
     *
     * See the developer guide, "Ordinary effects — BlockCorruptionEffect".
     * @param requestedMode user-selected mode
     * @param seed determines repeatable choices
     * @param pairId identifies the first block of the pair
     * @return selected concrete mode, unchanged if not mixed
     */
    private static Mode selectPairMode(Mode requestedMode, long seed, long pairId) {
        if (requestedMode != Mode.MIXED) {
            return requestedMode;
        }
        // ProceduralRandom (Stafford Mix13): divide [0, 1) into equal mode-selection intervals.
        double random = ProceduralRandom.stableRandom(seed, pairId, MIXED_MODE_PROPERTY);
        return MIXED_MODES[(int) (random * MIXED_MODES.length)];
    }

    /**
     * Copies a common source fragment into both destinations if the pair is activated.
     *
     * See the developer guide, "Ordinary effects — BlockCorruptionEffect".
     * @param frame original and writable pixels and image dimensions
     * @param first first destination block
     * @param second adjacent destination block
     * @param earliestSourceX smallest permitted common source column
     * @param latestSourceX largest permitted common source column
     * @param maxHorizontalShift maximum allowed horizontal displacement in pixels
     * @param maxVerticalShift maximum allowed vertical displacement in pixels
     * @param activationProbability probability of activating the pair [0, 1]
     * @param context EffectContext record [random seed, elapsed time]
     * @param pairId identifies the first block of the pair
     */
    private static void repeatBlockPair(FramePixels frame, Block first, Block second,
                                        int earliestSourceX, int latestSourceX, int maxHorizontalShift,
                                        int maxVerticalShift, double activationProbability,
                                        EffectContext context, long pairId) {
        if (!isBlockActivated(context.seed(), pairId, activationProbability)) {
            return;
        }

        // Clamp the proposed displacement to the shared interval; do not resample it.
        // This keeps both destinations within their displacement limits.
        int sourceX = PixelCoordinates.clampSourceCoordinate((long) first.x() + calculateRandomShift(context, pairId,
                HORIZONTAL_SHIFT_PROPERTY, maxHorizontalShift), earliestSourceX, latestSourceX);
        int sourceY = PixelCoordinates.clampSourceCoordinate((long) first.y() + calculateRandomShift(context, pairId,
                VERTICAL_SHIFT_PROPERTY, maxVerticalShift), 0, frame.height() - first.height());

        copyBlock(frame, first, sourceX, sourceY, ColorRotation.NONE);
        copyBlock(frame, second, sourceX, sourceY, ColorRotation.NONE);
    }

    /**
     * Copies an activated block from a bounded source location, optionally rotating its RGB channels.
     *
     * See the developer guide, "Ordinary effects — BlockCorruptionEffect".
     * @param frame original and writable pixels and image dimensions
     * @param block destination block
     * @param maxHorizontalShift maximum allowed horizontal displacement in pixels
     * @param maxVerticalShift maximum allowed vertical displacement in pixels
     * @param activationProbability probability of activating the block [0, 1]
     * @param mode concrete corruption mode; repetition falls back to displacement here
     * @param context EffectContext record [random seed, elapsed time]
     */
    private static void corruptSingleBlock(FramePixels frame, Block block, int maxHorizontalShift,
                                           int maxVerticalShift, double activationProbability,
                                           Mode mode, EffectContext context) {
        long blockId = PixelCoordinates.packCoordinates(block.x(), block.y());
        if (!isBlockActivated(context.seed(), blockId, activationProbability)) {
            return;
        }

        int sourceX = PixelCoordinates.clampSourceCoordinate((long) block.x() + calculateRandomShift(context, blockId,
                HORIZONTAL_SHIFT_PROPERTY, maxHorizontalShift), 0, frame.width() - block.width());
        int sourceY = PixelCoordinates.clampSourceCoordinate((long) block.y() + calculateRandomShift(context, blockId,
                VERTICAL_SHIFT_PROPERTY, maxVerticalShift), 0, frame.height() - block.height());

        ColorRotation rotation = ColorRotation.NONE;
        if (mode == Mode.COLOR_CORRUPTION) {
            // ProceduralRandom (Stafford Mix13): choose either channel rotation with equal probability.
            double random = ProceduralRandom.stableRandom(context.seed(), blockId, COLOR_ROTATION_PROPERTY);
            rotation = random < FIRST_COLOR_ROTATION_PROBABILITY
                    ? ColorRotation.GREEN_BLUE_RED : ColorRotation.BLUE_RED_GREEN;
        }
        copyBlock(frame, block, sourceX, sourceY, rotation);
    }

    /**
     * Determines whether a block or repetition pair is selected, independently of elapsed time.
     *
     * See the developer guide, "Ordinary effects — BlockCorruptionEffect".
     * @param seed determines the random pattern
     * @param blockId identifies a block or pair
     * @param probability activation probability [0, 1]
     * @return true if the fixed random value is below the probability
     */
    private static boolean isBlockActivated(long seed, long blockId, double probability) {
        // ProceduralRandom (Stafford Mix13): a fixed value preserves the selected blocks across frames.
        return ProceduralRandom.stableRandom(seed, blockId, ACTIVATION_PROPERTY) < probability;
    }

    /**
     * Calculates a signed, whole-pixel shift that fluctuates over time without exceeding its limit.
     *
     * See the developer guide, "Ordinary effects — BlockCorruptionEffect".
     * @param context EffectContext record [random seed, elapsed time]
     * @param blockId identifies the block or pair
     * @param propertyId identifies the horizontal or vertical displacement
     * @param maximumShift maximum absolute displacement in pixels
     * @return signed displacement in pixels
     */
    private static int calculateRandomShift(EffectContext context, long blockId, int propertyId,
                                            int maximumShift) {
        if (maximumShift == 0) {
            return 0;
        }

        // ProceduralRandom (Stafford Mix13): a signed sample allows shifts in either direction.
        double baseShift = ProceduralRandom.stableSignedRandom(context.seed(), blockId, propertyId);
        // Smoothstep interpolation in ProceduralRandom varies the distance, not the direction,
        // so a fragment does not jump to unrelated locations every frame.
        double shiftMultiplier = MINIMUM_SHIFT_MULTIPLIER + SHIFT_VARIATION_RANGE * ProceduralRandom.smoothRandom(
                context.seed(), blockId, propertyId + TIME_VARYING_PROPERTY_OFFSET,
                context.elapsedTimeSeconds(), SHIFT_VARIATION_HZ);
        return (int) Math.round(baseShift * shiftMultiplier * maximumShift);
    }

    /**
     * Copies a rectangular fragment from the original pixel array, moving opacity with its colors.
     *
     * See the developer guide, "Ordinary effects — BlockCorruptionEffect".
     * @param frame original and writable pixels and image dimensions
     * @param destination destination block
     * @param sourceX left source column
     * @param sourceY top source row
     * @param rotation optional RGB channel rotation
     */
    private static void copyBlock(FramePixels frame, Block destination, int sourceX, int sourceY,
                                  ColorRotation rotation) {
        for (int row = 0; row < destination.height(); row++) {
            int from = (sourceY + row) * frame.width() + sourceX;
            int to = (destination.y() + row) * frame.width() + destination.x();

            if (rotation == ColorRotation.NONE) {
                System.arraycopy(frame.source(), from, frame.destination(), to, destination.width());
            } else {
                for (int column = 0; column < destination.width(); column++) {
                    frame.destination()[to + column] = rotatePixelColors(frame.source()[from + column], rotation);
                }
            }
        }
    }

    /**
     * Cyclically rearranges the three RGB channels while retaining the original alpha channel.
     *
     * See the developer guide, "Ordinary effects — BlockCorruptionEffect".
     * @param pixel packed ARGB pixel (alpha, red, green, blue)
     * @param rotation new order of the RGB channels
     * @return packed pixel with the chosen channel order and unchanged opacity
     */
    private static int rotatePixelColors(int pixel, ColorRotation rotation) {
        // Java ColorModel.getRGBdefault(): shared ARGB shifts and masks describe the packed layout.
        int red = ARGB.getRed(pixel);
        int green = ARGB.getGreen(pixel);
        int blue = ARGB.getBlue(pixel);
        int alpha = ARGB.getAlpha(pixel);

        return switch (rotation) {
            case GREEN_BLUE_RED -> ARGB.packPixel(alpha, green, blue, red);
            case BLUE_RED_GREEN -> ARGB.packPixel(alpha, blue, red, green);
            case NONE -> pixel;
        };
    }

    /** Fragment operations; mixed mode selects one operation per horizontal pair. */
    public enum Mode {
        /** Copy fragments from displaced source positions. */
        DISPLACEMENT,
        /** Copy a common source fragment into repeated blocks. */
        REPETITION,
        /** Permute the color channels. */
        COLOR_CORRUPTION,
        /** Select a concrete mode for each block. */
        MIXED
    }

    /**
     * Immutable manual settings; artistic recommendations do not restrict valid values.
     * @param blockSizeFraction square side relative to image height, in (0, 1]
     * @param blockActivationProbability activation probability per block, or per pair when repetition has a valid common source, in [0, 1]
     * @param maxShiftFraction maximum source displacement relative to each image axis, in [0, 1]
     * @param mode type of fragment corruption
     */
    public record Parameters(
            @ParameterInfo(description = "Nominal square fragment side.",
                    unit = "fraction of image height",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE, minimumInclusive = false,
                    thresholds = BlockCorruptionThresholds.class,
                    artisticRange = "blockSizeFraction")
            double blockSizeFraction,
            @ParameterInfo(description = "Chance of corrupting a block or eligible repetition pair.",
                    unit = "probability",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = BlockCorruptionThresholds.class,
                    artisticRange = "blockActivationProbability")
            double blockActivationProbability,
            @ParameterInfo(description = "Maximum source displacement along each axis.",
                    unit = "fraction of active image dimension",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = BlockCorruptionThresholds.class,
                    artisticRange = "maxShiftFraction")
            double maxShiftFraction,
            @ParameterInfo(description = "Kind of fragment corruption.")
            Mode mode) {
        /**
         * Creates validated block corruption settings.
         *
         * See the developer guide, "Ordinary effects — BlockCorruptionEffect".
         * @param blockSizeFraction square side relative to image height, in (0, 1]
         * @param blockActivationProbability activation probability per block, or per pair when repetition has a valid common source, in [0, 1]
         * @param maxShiftFraction maximum source displacement relative to each axis, in [0, 1]
         * @param mode type of fragment corruption
         * @throws IllegalArgumentException for invalid fractions or zero block size
         * @throws NullPointerException if mode is null
         */
        public Parameters {
            ParameterValidation.validateNormalizedValue(blockSizeFraction, "blockSizeFraction");
            if (blockSizeFraction == ParameterValidation.MINIMUM_NORMALIZED_VALUE) {
                throw new IllegalArgumentException("Block size must be positive");
            }
            ParameterValidation.validateNormalizedValue(blockActivationProbability, "blockActivationProbability");
            ParameterValidation.validateNormalizedValue(maxShiftFraction, "maxShiftFraction");
            Objects.requireNonNull(mode, "mode");
        }
    }

    /**
     * Pixel arrays and image dimensions for one invocation.
     * @param source original packed ARGB pixels, read only during copying
     * @param destination independently writable packed ARGB pixels
     * @param width image width in pixels
     * @param height image height in pixels
     */
    private record FramePixels(int[] source, int[] destination, int width, int height) {}

    /**
     * Destination rectangle in pixels.
     * @param x left column
     * @param y top row
     * @param width number of columns; zero represents an absent second block
     * @param height number of rows
     */
    private record Block(int x, int y, int width, int height) {}

    /** Output order of the original red, green and blue channels. */
    private enum ColorRotation {
        /** Leave channel order unchanged. */
        NONE,
        /** Rotate green, blue and red into the output red, green and blue slots. */
        GREEN_BLUE_RED,
        /** Rotate blue, red and green into the output red, green and blue slots. */
        BLUE_RED_GREEN
    }
}
