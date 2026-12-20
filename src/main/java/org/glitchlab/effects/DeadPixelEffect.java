package org.glitchlab.effects;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.internal.ARGB;
import org.glitchlab.internal.ImageSupport;
import org.glitchlab.internal.ParameterValidation;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.thresholds.DeadPixelThresholds;
import org.glitchlab.internal.PixelCoordinates;
import org.glitchlab.internal.ProceduralRandom;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Objects;

import static org.glitchlab.internal.ARGB.MAX_CHANNEL_VALUE;

/**
 * Simulates persistent display damage at individual pixels, rows and columns.
 * Defects stay in the same positions throughout a video for a given seed and resolution.
 * Damaged rows take precedence over damaged columns, and both take precedence over individual pixels.
 * Fully transparent pixels retain their original hidden RGB values.
 */
public final class DeadPixelEffect implements FrameEffect<DeadPixelEffect.Parameters> {
    // Separate random property identifiers for ProceduralRandom (see its Mix13 attribution).
    // These identifiers are kept from the original implementation to preserve seeded results.
    /** Seeded address for individual pixel selection. */
    private static final int PIXEL_DAMAGE_RANDOM_ID = 0;
    /** Seeded address for an individual damaged pixel color. */
    private static final int PIXEL_COLOR_RANDOM_ID = 1;
    /** Seeded address for row selection. */
    private static final int ROW_SELECTION_RANDOM_ID = 2;
    /** Seeded address for a damaged row color. */
    private static final int ROW_COLOR_RANDOM_ID = 3;
    /** Seeded address for column selection. */
    private static final int COLUMN_SELECTION_RANDOM_ID = 4;
    /** Seeded address for a damaged column color. */
    private static final int COLUMN_COLOR_RANDOM_ID = 5;

    // Replacement colors contain RGB only, leaving alpha to be copied from the source pixel.
    /** Black replacement with no alpha bits. */
    private static final int BLACK_RGB = 0;
    /** Fully red replacement with no alpha bits. */
    private static final int RED_RGB = ARGB.packRGB(MAX_CHANNEL_VALUE, 0, 0);
    /** Fully green replacement with no alpha bits. */
    private static final int GREEN_RGB = ARGB.packRGB(0, MAX_CHANNEL_VALUE, 0);
    /** Fully blue replacement with no alpha bits. */
    private static final int BLUE_RGB = ARGB.packRGB(0, 0, MAX_CHANNEL_VALUE);
    /** Ordered palette of primary colors. */
    private static final int[] STUCK_RGB_COLORS = {RED_RGB, GREEN_RGB, BLUE_RGB};
    /** Ordered palette containing black and all supported stuck-primary colors. */
    private static final int[] MIXED_COLORS = {RED_RGB, GREEN_RGB, BLUE_RGB, BLACK_RGB};
    /** Sentinel outside the RGB-only color range, indicating no replacement. */
    private static final int NO_DAMAGE = -1; // Negative values cannot represent an RGB-only color.

    /**
     * Creates an effect with no stored state.
     * See the developer guide, "Ordinary effects — DeadPixelEffect".
     */
    public DeadPixelEffect() {}

    /**
     * Replaces selected RGB colors without changing opacity or the source image.
     * See the developer guide, "Ordinary effects — DeadPixelEffect".
     * @param input image to process
     * @param parameters pixel damage probability, damaged line counts and replacement color mode
     * @param context EffectContext record [random seed, elapsed time]; elapsed time is unused
     * @return independent ARGB image with the selected defects
     * @throws NullPointerException if any argument is null
     */
    @Override
    public BufferedImage apply(BufferedImage input, Parameters parameters, EffectContext context) {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(context, "context");
        BufferedImage output = ImageSupport.createARGBCopy(input);

        if (parameters.pixelDamageProbability() == 0
                && parameters.damagedRows() == 0 && parameters.damagedColumns() == 0) {
            return output;
        }

        long seed = context.seed();
        ColorMode mode = parameters.colorMode();
        int[] rowColors = selectDamagedLineColors(output.getHeight(), parameters.damagedRows(),
                seed, ROW_SELECTION_RANDOM_ID, ROW_COLOR_RANDOM_ID, mode);
        int[] columnColors = selectDamagedLineColors(output.getWidth(), parameters.damagedColumns(),
                seed, COLUMN_SELECTION_RANDOM_ID, COLUMN_COLOR_RANDOM_ID, mode);
        applyPixelDamage(output, parameters, seed, rowColors, columnColors);
        return output;
    }

    /**
     * Selects distinct damaged rows or columns and assigns a replacement color to each.
     * Line positions begin in index order. Each selection swaps a remaining position
     * into the selected prefix, excluding that position from subsequent selections.
     * Uses a partial Fisher-Yates shuffle: Fisher and Yates (1938), array-based method
     * by Richard Durstenfeld, Algorithm 235: Random Permutation (1964).
     * Reference: https://xlinux.nist.gov/dads/HTML/fisherYatesShuffle.html
     * See the developer guide, "Ordinary effects — DeadPixelEffect".
     * @param dimension number of available rows or columns
     * @param requestedCount number of lines to damage, capped at dimension
     * @param seed identifies the fixed defect pattern
     * @param selectionRandomId random property identifier for selecting lines
     * @param colorRandomId separate random property identifier for choosing colors
     * @param mode allowed replacement colors
     * @return array indexed by line position, containing RGB colors or NO_DAMAGE
     */
    private static int[] selectDamagedLineColors(int dimension, int requestedCount, long seed,
            int selectionRandomId, int colorRandomId, ColorMode mode) {
        int[] colors = new int[dimension];
        Arrays.fill(colors, NO_DAMAGE);
        int count = Math.min(requestedCount, dimension);
        if (count == 0) {
            return colors;
        }

        int[] linePositions = new int[dimension];
        for (int linePosition = 0; linePosition < dimension; linePosition++) {
            linePositions[linePosition] = linePosition;
        }

        // Partial Fisher-Yates shuffle (Durstenfeld, 1964): select a random line from
        // the unselected portion of the array, then swap it into the selected portion.
        // This prevents duplicates. Stopping after count selections avoids a full shuffle.
        // Increasing count keeps all previously selected lines because the random choices
        // depend on seed and selection number, not on the requested count.
        for (int selectedCount = 0; selectedCount < count; selectedCount++) {
            int remainingCount = dimension - selectedCount;
            double random = ProceduralRandom.stableRandom(seed, selectedCount, selectionRandomId);
            int remainingPositionIndex = selectedCount + (int) (random * remainingCount);

            int linePosition = linePositions[remainingPositionIndex];
            linePositions[remainingPositionIndex] = linePositions[selectedCount];
            linePositions[selectedCount] = linePosition;

            // Use the actual line position so its color is independent of selection order.
            double colorRandom = ProceduralRandom.stableRandom(seed, linePosition, colorRandomId);
            colors[linePosition] = selectReplacementColor(mode, colorRandom);
        }
        return colors;
    }

    /**
     * Applies line and individual pixel damage, preserving all original alpha values.
     * See the developer guide, "Ordinary effects — DeadPixelEffect".
     * @param output independently owned ARGB image, modified in place
     * @param parameters pixel damage probability and color mode
     * @param seed identifies the fixed defect pattern
     * @param rowColors replacement RGB per row, or NO_DAMAGE
     * @param columnColors replacement RGB per column, or NO_DAMAGE
     */
    private static void applyPixelDamage(BufferedImage output, Parameters parameters, long seed,
            int[] rowColors, int[] columnColors) {
        int width = output.getWidth();
        int height = output.getHeight();
        int[] pixels = ImageSupport.getWritableARGBPixels(output);

        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int index = y * width + x;
                int original = pixels[index];
                if (ARGB.getAlpha(original) == 0) {
                    continue;
                }

                // Only consider individual damage when neither line supplies a color.
                int replacementRgb = rowColors[y];
                if (replacementRgb == NO_DAMAGE) {
                    replacementRgb = columnColors[x];
                }
                if (replacementRgb == NO_DAMAGE && parameters.pixelDamageProbability() > 0) {
                    replacementRgb = selectIndividualPixelColor(x, y, parameters, seed);
                }
                if (replacementRgb != NO_DAMAGE) {
                    pixels[index] = ARGB.replaceRGB(original, replacementRgb);
                }
            }
        }
    }

    /**
     * Determines whether an individual pixel is damaged and, if so, chooses its RGB color.
     * See the developer guide, "Ordinary effects — DeadPixelEffect".
     * @param x pixel column
     * @param y pixel row
     * @param parameters damage probability and color mode
     * @param seed identifies the fixed defect pattern
     * @return replacement RGB or NO_DAMAGE if the pixel is unaffected
     */
    private static int selectIndividualPixelColor(int x, int y, Parameters parameters, long seed) {
        long pixelId = PixelCoordinates.packCoordinates(x, y);
        double random = ProceduralRandom.stableRandom(seed, pixelId, PIXEL_DAMAGE_RANDOM_ID);
        if (random < parameters.pixelDamageProbability()) {
            double colorRandom = ProceduralRandom.stableRandom(seed, pixelId, PIXEL_COLOR_RANDOM_ID);
            return selectReplacementColor(parameters.colorMode(), colorRandom);
        }
        return NO_DAMAGE;
    }

    /**
     * Maps a random fraction to one of the allowed replacement colors.
     * Each color occupies an equally sized portion of the random interval [0, 1).
     * See the developer guide, "Ordinary effects — DeadPixelEffect".
     * @param mode allowed color palette
     * @param random random fraction in [0, 1)
     * @return RGB color without alpha
     */
    private static int selectReplacementColor(ColorMode mode, double random) {
        if (mode == ColorMode.BLACK) {
            return BLACK_RGB;
        }
        int[] palette = STUCK_RGB_COLORS;
        if (mode == ColorMode.MIXED) {
            palette = MIXED_COLORS;
        }
        return palette[(int) (random * palette.length)];
    }

    /** Available replacement colors; MIXED includes black, red, green and blue. */
    public enum ColorMode {
        /** Use black replacements. */
        BLACK,
        /** Use primary-color replacements. */
        STUCK_RGB,
        /** Choose black or a primary color. */
        MIXED
    }

    /**
     * Settings for persistent display damage.
     * @param pixelDamageProbability probability of individual damage [0, 1] for a nontransparent
     *                               pixel not already covered by a damaged row or column
     * @param damagedRows number of distinct full-width damaged rows, capped at image height
     * @param damagedColumns number of distinct full-height damaged columns, capped at image width
     * @param colorMode allowed replacement colors
     */
    public record Parameters(
            @ParameterInfo(description = "Chance of damaging an individual pixel.",
                    unit = "probability",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = DeadPixelThresholds.class,
                    artisticRange = "pixelDamageProbability")
            double pixelDamageProbability,
            @ParameterInfo(description = "Requested number of damaged rows.",
                    unit = "rows",
                    minimum = ParameterValidation.MINIMUM_NONNEGATIVE_COUNT, maximum = Integer.MAX_VALUE,
                    thresholds = DeadPixelThresholds.class,
                    artisticRange = "damagedRows")
            int damagedRows,
            @ParameterInfo(description = "Requested number of damaged columns.",
                    unit = "columns",
                    minimum = ParameterValidation.MINIMUM_NONNEGATIVE_COUNT, maximum = Integer.MAX_VALUE,
                    thresholds = DeadPixelThresholds.class,
                    artisticRange = "damagedColumns")
            int damagedColumns,
            @ParameterInfo(description = "Appearance of damaged pixels.")
            ColorMode colorMode) {
        /**
         * Validates probability, line counts and color mode.
         * See the developer guide, "Ordinary effects — DeadPixelEffect".
         * @throws IllegalArgumentException if probability is outside [0, 1], nonfinite,
         *                                  or either line count is negative
         * @throws NullPointerException if colorMode is null
         */
        public Parameters {
            ParameterValidation.validateNormalizedValue(pixelDamageProbability, "pixelDamageProbability");
            if (damagedRows < ParameterValidation.MINIMUM_NONNEGATIVE_COUNT || damagedColumns < ParameterValidation.MINIMUM_NONNEGATIVE_COUNT) {
                throw new IllegalArgumentException("Damaged line counts must be nonnegative");
            }
            Objects.requireNonNull(colorMode, "colorMode");
        }
    }
}
