package org.glitchlab.effects;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.thresholds.ScanLineThresholds;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.internal.ARGB;
import org.glitchlab.internal.ImageSupport;
import org.glitchlab.internal.ParameterValidation;
import org.glitchlab.internal.ProceduralRandom;

import java.awt.image.BufferedImage;
import java.util.Objects;

// Java ColorModel.getRGBdefault(): packed 8-bit alpha, red, green and blue.
import static org.glitchlab.internal.ARGB.MAX_CHANNEL_VALUE;

/** Draws evenly spaced dark horizontal lines without moving the underlying pixels. */
public final class ScanLineEffect implements FrameEffect<ScanLineEffect.Parameters> {
    // Existing artistic settings; their exact original selection rationale is undocumented.
    /** Fraction of full line darkness used in the transition. */
    private static final double TRANSITION_DARKNESS_MULTIPLIER = 0.3;
    // The existing edge-softening interval is one pixel at any image size.
    /** Width of edge softening in output pixels, independent of image scale. */
    private static final double TRANSITION_WIDTH_PIXELS = 1;
    /** Rate of random darkness control values per second. */
    private static final double DARKNESS_FREQUENCY_HZ = 3;
    // Maximum random adjustment in RGB channel units, equivalent to 10 / 255 of full darkness.
    /** Maximum random adjustment in the native 8-bit channel units. */
    private static final int MAX_DARKNESS_VARIATION = 10;
    /** Seeded property address for darkness variation. */
    private static final long DARKNESS_RANDOM_PROPERTY = 0;
    // Half the 8-bit channel range, rounded down, for rounding integer division.
    /** Half-channel offset for rounding the integer blend calculation. */
    private static final int ROUNDING_OFFSET = MAX_CHANNEL_VALUE / 2;

    /**
     * Creates a stateless scanline effect.
     * See the developer guide, "Ordinary effects — ScanLineEffect".
     */
    public ScanLineEffect() {}

    /**
     * Darkens horizontal lines while preserving the original alpha channel.
     * See the developer guide, "Ordinary effects — ScanLineEffect".
     * @param input image to process without modifying it
     * @param parameters scanline count, thickness, darkness and transition settings
     * @param context EffectContext record [random seed, elapsed time]
     * @return independently owned ARGB image of the same dimensions
     * @throws NullPointerException if any argument is null
     */
    @Override
    public BufferedImage apply(BufferedImage input, Parameters parameters, EffectContext context) {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(context, "context");
        BufferedImage output = ImageSupport.createARGBCopy(input);
        int baseDarkness = (int) Math.round(parameters.darkness() * MAX_CHANNEL_VALUE);
        if (baseDarkness == 0 || parameters.thicknessFraction() == 0) {
            return output;
        }

        double[] rowDarkness = calculateRowDarkness(output.getHeight(), baseDarkness, parameters, context);
        darkenImageRows(output, rowDarkness);
        return output;
    }

    /**
     * Calculates the amount of darkening for each pixel row, including partial coverage.
     * See the developer guide, "Ordinary effects — ScanLineEffect".
     * @param height image height in pixels
     * @param baseDarkness darkness before random variation, from 0 (unchanged) to 255 (black)
     * @param parameters scanline settings
     * @param context EffectContext record [random seed, elapsed time]
     * @return one darkness value per pixel row, before rounding to an integer
     */
    private static double[] calculateRowDarkness(int height, int baseDarkness, Parameters parameters,
                                                  EffectContext context) {
        int lineCount = Math.min(height, parameters.nominalScanlineCount());
        // Spacing is the distance between consecutive line starts, not the line thickness.
        // Thickness is a fraction of that distance, leaving the rest as a gap.
        double spacing = (double) height / lineCount;
        double[] rowDarkness = new double[height];
        int currentDarkness = calculateLineDarkness(baseDarkness, parameters, context, 0);

        for (int line = 0; line < lineCount; line++) {
            boolean hasNextLine = line + 1 < lineCount;
            double lineStart = line * spacing;

            // For the last line, use the image bottom to avoid rounding past it.
            double nextLineStart = height;
            int nextDarkness = 0;
            if (hasNextLine) {
                nextLineStart = (line + 1) * spacing;
                nextDarkness = calculateLineDarkness(baseDarkness, parameters, context, line + 1);
            }

            double lineEnd = Math.min(nextLineStart, lineStart + spacing * parameters.thicknessFraction());
            addDarknessToCoveredRows(rowDarkness, lineStart, lineEnd, currentDarkness);

            if (parameters.transitionLines()) {
                addTransitionDarkness(rowDarkness, lineEnd, nextLineStart, currentDarkness,
                        nextDarkness, hasNextLine);
            }
            currentDarkness = nextDarkness;
        }
        return rowDarkness;
    }

    /**
     * Calculates the darkness of one line, optionally varying it smoothly over time.
     * See the developer guide, "Ordinary effects — ScanLineEffect".
     * @param baseDarkness darkness before random variation, from 0 (unchanged) to 255 (black)
     * @param parameters scanline settings
     * @param context EffectContext record [random seed, elapsed time]
     * @param line index of the scanline, not the pixel row
     * @return darkness in [0, 255]
     */
    private static int calculateLineDarkness(int baseDarkness, Parameters parameters,
                                             EffectContext context, int line) {
        if (!parameters.randomizeDarkness()) {
            return baseDarkness;
        }
        // ProceduralRandom uses Stafford’s Mix13 and cubic smoothstep; see its source and the README mathematical attributions.
        double signedVariation = ProceduralRandom.smoothSignedRandom(context.seed(), line, DARKNESS_RANDOM_PROPERTY,
                context.elapsedTimeSeconds(), DARKNESS_FREQUENCY_HZ);
        // Random variation may increase or decrease the base darkness. Limit its
        // magnitude to the smaller of the base value and the maximum variation.
        int change = (int) Math.round(signedVariation * Math.min(MAX_DARKNESS_VARIATION, baseDarkness));
        return Math.clamp(baseDarkness + change, 0, MAX_CHANNEL_VALUE);
    }

    /**
     * Adds faint darkening immediately after one line and before the next.
     * See the developer guide, "Ordinary effects — ScanLineEffect".
     * @param rowDarkness array to update
     * @param end end of the current dark line in pixel coordinates
     * @param next start of the next line, or bottom of the image
     * @param currentDarkness darkness of the current line
     * @param nextDarkness darkness of the next line
     * @param hasNextLine whether a following line exists
     */
    private static void addTransitionDarkness(double[] rowDarkness, double end, double next,
                                               int currentDarkness, int nextDarkness, boolean hasNextLine) {
        // The original renderer uses a one-pixel-wide transition on either side
        // of the gap, to soften hard edges without changing the line spacing.
        double trailingTransitionEnd = Math.min(next, end + TRANSITION_WIDTH_PIXELS);
        double leadingTransitionStart = next;
        if (hasNextLine) {
            leadingTransitionStart = Math.max(end, next - TRANSITION_WIDTH_PIXELS);
        }
        double trailingDarkness = currentDarkness * TRANSITION_DARKNESS_MULTIPLIER;
        double leadingDarkness = nextDarkness * TRANSITION_DARKNESS_MULTIPLIER;

        if (trailingTransitionEnd <= leadingTransitionStart) {
            addDarknessToCoveredRows(rowDarkness, end, trailingTransitionEnd, trailingDarkness);
            addDarknessToCoveredRows(rowDarkness, leadingTransitionStart, next, leadingDarkness);
        } else {
            // Use the darker transition where they overlap, rather than adding both.
            addDarknessToCoveredRows(rowDarkness, end, leadingTransitionStart, trailingDarkness);
            double overlapDarkness = Math.max(trailingDarkness, leadingDarkness);
            addDarknessToCoveredRows(rowDarkness, leadingTransitionStart, trailingTransitionEnd, overlapDarkness);
            addDarknessToCoveredRows(rowDarkness, trailingTransitionEnd, next, leadingDarkness);
        }
    }

    /**
     * Adds darkness in proportion to how much of each pixel row the line covers.
     * See the developer guide, "Ordinary effects — ScanLineEffect".
     * @param rowDarkness array to update
     * @param start start of the dark interval in pixel coordinates
     * @param end end of the dark interval in pixel coordinates
     * @param darkness full-coverage darkness to add
     */
    private static void addDarknessToCoveredRows(double[] rowDarkness, double start, double end,
                                                  double darkness) {
        if (end <= start || darkness == 0) {
            return;
        }
        for (int row = (int) Math.floor(start); row < (int) Math.ceil(end); row++) {
            // Each pixel row occupies one unit of height, from row to row + 1.
            // The length shared by the row and the line is therefore the fraction
            // of the row covered. Multiply darkness by this fraction so even
            // lines thinner than one pixel remain visible.
            double coveredRowFraction = Math.min(end, row + 1.0) - Math.max(start, row);
            rowDarkness[row] += darkness * coveredRowFraction;
        }
    }

    /**
     * Applies the calculated darkness to each row of the owned image.
     * See the developer guide, "Ordinary effects — ScanLineEffect".
     * @param output newly allocated ARGB image to modify
     * @param rowDarkness darkness of each row on a scale of 0 (unchanged) to 255 (black)
     */
    private static void darkenImageRows(BufferedImage output, double[] rowDarkness) {
        int[] pixels = ImageSupport.getWritableARGBPixels(output);
        int width = output.getWidth();
        for (int row = 0; row < output.getHeight(); row++) {
            int darkness = Math.clamp((int) Math.round(rowDarkness[row]), 0, MAX_CHANNEL_VALUE);
            if (darkness == 0) {
                continue;
            }
            int remainingBrightness = MAX_CHANNEL_VALUE - darkness;
            for (int i = row * width; i < (row + 1) * width; i++) {
                pixels[i] = darkenPixel(pixels[i], remainingBrightness);
            }
        }
    }

    /**
     * Reduces the red, green and blue values by the same proportion, retaining alpha.
     * See the developer guide, "Ordinary effects — ScanLineEffect".
     * @param color original packed ARGB pixel
     * @param remainingBrightness brightness to retain on a scale of 0 (black) to 255 (unchanged)
     * @return packed ARGB pixel with reduced RGB values
     */
    private static int darkenPixel(int color, int remainingBrightness) {
        // Multiply each RGB channel by the fraction of brightness retained.
        // Adding half the maximum channel value before integer division rounds
        // to the nearest integer instead of truncating. Alpha is not scaled.
        // Channel layout and range: Java ColorModel.getRGBdefault(); see ARGB.
        int red = (ARGB.getRed(color) * remainingBrightness + ROUNDING_OFFSET) / MAX_CHANNEL_VALUE;
        int green = (ARGB.getGreen(color) * remainingBrightness + ROUNDING_OFFSET) / MAX_CHANNEL_VALUE;
        int blue = (ARGB.getBlue(color) * remainingBrightness + ROUNDING_OFFSET) / MAX_CHANNEL_VALUE;
        return ARGB.replaceRGB(color, ARGB.packRGB(red, green, blue));
    }

    /**
     * Settings for the full-image scanline pattern. Spatial selection belongs to EffectRegion.
     * @param nominalScanlineCount nominal count across the full image height, at least one
     * @param thicknessFraction fraction of the spacing occupied by each dark line [0, 1]
     * @param darkness base fraction of RGB brightness removed at full line coverage [0, 1];
     *                 random variation may increase or decrease this value
     * @param randomizeDarkness whether darkness varies smoothly over time
     * @param transitionLines whether to soften line edges with faint transitions
     */
    public record Parameters(
            @ParameterInfo(description = "Requested line count across the full image height; rendering caps it at pixel rows.",
                    unit = "lines",
                    minimum = MINIMUM_SCANLINE_COUNT,
                    thresholds = ScanLineThresholds.class,
                    artisticRange = "nominalScanlineCount")
            int nominalScanlineCount,
            @ParameterInfo(description = "Portion of the spacing between line starts occupied by a dark line.",
                    unit = "fraction of line spacing",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = ScanLineThresholds.class,
                    artisticRange = "thickness",
                    dependsOn = "nominalScanlineCount")
            double thicknessFraction,
            @ParameterInfo(description = "Base darkening; zero leaves RGB unchanged and one darkens fully covered pixels to black.",
                    unit = "fraction",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = ScanLineThresholds.class,
                    artisticRange = "darkness")
            double darkness,
            @ParameterInfo(description = "Vary darkness over time.")
            boolean randomizeDarkness,
            @ParameterInfo(description = "Add faint transitions at scanline edges.")
            boolean transitionLines) {
        private static final int MINIMUM_SCANLINE_COUNT = 1;

        /**
         * Validates manual settings independently of artistic thresholds.
         * See the developer guide, "Ordinary effects — ScanLineEffect".
         * @throws IllegalArgumentException if the count is not positive or a fraction is outside [0, 1]
         */
        public Parameters {
            ParameterValidation.validateNormalizedValue(thicknessFraction, "thicknessFraction");
            ParameterValidation.validateNormalizedValue(darkness, "darkness");
            if (nominalScanlineCount < MINIMUM_SCANLINE_COUNT) {
                throw new IllegalArgumentException("Scanline count must be positive");
            }
        }
    }
}
