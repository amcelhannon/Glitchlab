package org.glitchlab.effects;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.internal.ARGB;
import org.glitchlab.internal.ColorMath;
import org.glitchlab.internal.ImageSupport;
import org.glitchlab.internal.ParameterValidation;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.thresholds.SignalDropoutThresholds;
import org.glitchlab.internal.ProceduralRandom;

import java.awt.image.BufferedImage;
import java.util.Objects;

// Java packed ARGB layout: ColorModel.getRGBdefault(); see ARGB and the README mathematical attributions.
import static org.glitchlab.internal.ARGB.MAX_CHANNEL_VALUE;

/** Simulates intermittent signal loss in persistent horizontal bands. */
public final class SignalDropoutEffect implements FrameEffect<SignalDropoutEffect.Parameters> {
    // Inherited artistic settings; the original selection rationale is undocumented.
    /** Rate of signal-loss control samples per second. */
    private static final double CONTROL_FREQUENCY_HZ = 1.5;
    /** Control values at or below this threshold leave the band intact. */
    private static final double FULL_RECOVERY_THRESHOLD = .15;
    /** Width of the control interval from full recovery to full loss. */
    private static final double LOSS_TRANSITION_WIDTH = .60;
    /** Native 8-bit gray used for washed-out replacement. */
    private static final int WASHED_OUT_GRAY = 210;

    // Preserve the original random addresses: band index for the first three properties,
    // row-major pixel index for static texture. These IDs distinguish properties, not streams.
    /** Seeded property address for band selection. */
    private static final long BAND_ACTIVATION = 0;
    /** Independent address for the animated loss envelope. */
    private static final long BAND_LOSS = 1;
    /** Seeded address for the replacement appearance. */
    private static final long BAND_MODE = 2;
    /** Seeded property address for the static replacement samples. */
    private static final long PIXEL_STATIC = 3;
    /** Number of concrete replacement modes selectable in mixed mode. */
    private static final int REPLACEMENT_MODE_COUNT = 3;

    /**
     * Creates a stateless signal dropout renderer.
     * See the developer guide, "Ordinary effects — SignalDropoutEffect".
     */
    public SignalDropoutEffect() {}

    /**
     * Selects horizontal bands that intermittently fade toward a fixed replacement pattern.
     * Band activation, replacement mode and static texture remain fixed for a given seed
     * and geometry; only the loss strength changes with elapsed time. RGB is blended even
     * for fully transparent pixels, while every original alpha value is preserved.
     * Zero band height, activation probability or strength returns an independent unchanged copy.
     *
     * See the developer guide, "Ordinary effects — SignalDropoutEffect".
     * @param input original image, left unchanged
     * @param parameters band height, activation probability, maximum blend and replacement mode
     * @param context EffectContext record [random seed, elapsed time]
     * @return new TYPE_INT_ARGB image with independent pixel storage and unchanged dimensions
     * @throws NullPointerException if any argument is null
     * @throws IllegalArgumentException if a selected band's procedural time exceeds supported precision
     */
    @Override
    public BufferedImage apply(BufferedImage input, Parameters parameters, EffectContext context) {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(context, "context");
        BufferedImage output = ImageSupport.createARGBCopy(input);

        if (parameters.bandHeightFraction() == 0 || parameters.bandActivationProbability() == 0 || parameters.strength() == 0) {
            return output;
        }

        int width = output.getWidth();
        int height = output.getHeight();
        int[] pixels = ImageSupport.getWritableARGBPixels(output);
        double nominalBandHeight = Math.max(1, height * parameters.bandHeightFraction());

        int startRow = 0;
        for (int bandIndex = 0; startRow < height; bandIndex++) {
            // Round each boundary from its ideal position to avoid accumulating rounding error.
            // Guarantee progress by at least one row and clip the final band to the image.
            // Use long intermediates so a boundary beyond the image cannot overflow an int.
            int endRow = (int) Math.min(height, Math.max((long) startRow + 1,
                    Math.round((bandIndex + 1L) * nominalBandHeight)));

            if (ProceduralRandom.stableRandom(context.seed(), bandIndex, BAND_ACTIVATION) < parameters.bandActivationProbability()) {
                double blend = calculateLossBlend(context, bandIndex, parameters.strength());
                if (blend > 0) {
                    Mode mode = resolveBandMode(parameters.mode(), context.seed(), bandIndex);
                    applyBand(pixels, startRow * width, endRow * width, mode, context.seed(), blend);
                }
            }
            startRow = endRow;
        }
        return output;
    }

    /**
     * Maps a smoothly changing random control value to the actual replacement blend.
     * Low values produce full recovery; high values produce the maximum requested loss.
     *
     * See the developer guide, "Ordinary effects — SignalDropoutEffect".
     * @param context EffectContext record [random seed, elapsed time]
     * @param bandIndex zero-based band identifier
     * @param strength maximum replacement blend in [0, 1]
     * @return replacement blend between zero and strength
     * @throws IllegalArgumentException if procedural time exceeds supported precision
     */
    private static double calculateLossBlend(EffectContext context, int bandIndex, double strength) {
        // ProceduralRandom uses Stafford's Mix13 and cubic smoothstep (see its provenance).
        double loss = ProceduralRandom.smoothRandom(context.seed(), bandIndex, BAND_LOSS,
                context.elapsedTimeSeconds(), CONTROL_FREQUENCY_HZ);

        // Shift and scale the control value, then clamp to create intervals of full recovery
        // and maximum loss. The transition between them is continuous.
        return strength * Math.max(0, Math.min(1, (loss - FULL_RECOVERY_THRESHOLD) / LOSS_TRANSITION_WIDTH));
    }

    /**
     * Resolves MIXED to one of the three concrete replacement modes for the whole band.
     *
     * See the developer guide, "Ordinary effects — SignalDropoutEffect".
     * @param requestedMode selected replacement mode
     * @param seed random seed
     * @param bandIndex zero-based band identifier
     * @return a concrete mode, stable across elapsed times for the same seed and band
     */
    private static Mode resolveBandMode(Mode requestedMode, long seed, int bandIndex) {
        if (requestedMode != Mode.MIXED) {
            return requestedMode;
        }
        // Scaling [0, 1) partitions the random fraction into three equal-width intervals.
        int choice = (int) (REPLACEMENT_MODE_COUNT * ProceduralRandom.stableRandom(seed, bandIndex, BAND_MODE));
        return switch (choice) {
            case 0 -> Mode.DARK;
            case 1 -> Mode.WASHED_OUT;
            default -> Mode.STATIC;
        };
    }

    /**
     * Blends replacement gray into a contiguous band of the independently owned pixel array.
     *
     * See the developer guide, "Ordinary effects — SignalDropoutEffect".
     * @param pixels writable row-major ARGB array, modified in place
     * @param startIndex first pixel index, inclusive
     * @param endIndex first index after the band, exclusive
     * @param mode resolved replacement mode, never MIXED
     * @param seed random seed for stable per-pixel static
     * @param blend replacement blend in [0, 1]
     * @throws AssertionError if MIXED reaches this method
     */
    private static void applyBand(int[] pixels, int startIndex, int endIndex, Mode mode, long seed, double blend) {
        for (int index = startIndex; index < endIndex; index++) {
            int gray = switch (mode) {
                case DARK -> 0;
                case WASHED_OUT -> WASHED_OUT_GRAY;
                // Truncating a fraction scaled by the number of channel levels yields 0 through 255.
                case STATIC -> (int) ((MAX_CHANNEL_VALUE + 1) * ProceduralRandom.stableRandom(seed, index, PIXEL_STATIC));
                case MIXED -> throw new AssertionError("Unresolved mixed mode");
            };
            pixels[index] = ColorMath.blendRGBPreservingAlpha(pixels[index], ARGB.packRGB(gray, gray, gray), blend);
        }
    }

    /** Replacement appearances for a band experiencing signal loss. */
    public enum Mode {
        /** Fade toward black. */ DARK,
        /** Fade toward pale gray. */ WASHED_OUT,
        /** Fade toward stable per-pixel monochrome static. */ STATIC,
        /** Select a concrete replacement appearance separately for each band. */ MIXED
    }

    /**
     * Immutable settings for intermittent horizontal signal loss.
     *
     * @param bandHeightFraction nominal band height relative to image height [0, 1];
     *                           a positive height is at least one pixel, zero disables the effect
     * @param bandActivationProbability probability of selecting each band [0, 1], not guaranteed affected area
     * @param strength maximum replacement blend [0, 1]
     * @param mode replacement appearance
     */
    public record Parameters(
            @ParameterInfo(description = "Nominal height of a dropout band.",
                    unit = "fraction of image height",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = SignalDropoutThresholds.class,
                    artisticRange = "bandHeightFraction")
            double bandHeightFraction,
            @ParameterInfo(description = "Chance of activating a dropout band.",
                    unit = "probability",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = SignalDropoutThresholds.class,
                    artisticRange = "bandActivationProbability")
            double bandActivationProbability,
            @ParameterInfo(description = "Maximum blend of the replacement appearance.",
                    unit = "fraction",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = SignalDropoutThresholds.class,
                    artisticRange = "strength")
            double strength,
            @ParameterInfo(description = "Appearance of the replacement signal.")
            Mode mode) {
        /**
         * Validates technical limits, separately from the artistic threshold profile.
         *
         * See the developer guide, "Ordinary effects — SignalDropoutEffect".
         * @param bandHeightFraction nominal band height relative to image height [0, 1]
         * @param bandActivationProbability band activation probability [0, 1]
         * @param strength maximum replacement blend [0, 1]
         * @param mode nonnull replacement appearance
         * @throws IllegalArgumentException if a fraction is nonfinite or outside [0, 1]
         * @throws NullPointerException if mode is null
         */
        public Parameters {
            ParameterValidation.validateNormalizedValue(bandHeightFraction, "bandHeightFraction");
            ParameterValidation.validateNormalizedValue(bandActivationProbability, "bandActivationProbability");
            ParameterValidation.validateNormalizedValue(strength, "strength");
            Objects.requireNonNull(mode, "mode");
        }
    }
}
