package org.glitchlab.api.generation;

import java.util.Objects;
import org.glitchlab.thresholds.*;
import static org.glitchlab.api.generation.EffectCatalog.*;

/**
 * Selects representative weak and strong artistic settings for ordinary effects.
 * These are curated examples derived from the approved thresholds, not guaranteed
 * perceptual extrema. Coupled fields retain their original artistic rules; fewer
 * bits, for instance, produce stronger bit-depth reduction. The catalog constructs
 * and validates the final typed parameters, with no text conversion or random draws.
 */
public final class ArtisticExampleParameterGenerator {
    /** Prevents instantiation of this stateless parameter generator. */
    private ArtisticExampleParameterGenerator() { }

    /** Identifies the relatively weak or strong example. Preferred settings use the catalog directly. */
    public enum Strength {
        /** Representative lower-intensity artistic settings. */
        WEAK,
        /** Representative higher-intensity artistic settings. */
        STRONG
    }

    /** Generates the established representative artistic configuration for an ordinary effect.
     * @param definition authoritative typed effect definition
     * @param strength requested representative endpoint
     * @param <P> concrete parameter type
     * @return validated typed parameters
     * @throws IllegalArgumentException if no artistic example is defined for the effect
     */
    public static <P> P generate(EffectDefinition<P> definition, Strength strength) {
        Objects.requireNonNull(definition, "definition");
        boolean strong = Objects.requireNonNull(strength, "strength") == Strength.STRONG;
        return definition.createResolvedParameters(createExampleChoices(definition, strong), 0, SamplingOptions.defaults());
    }

    /** Selects the original threshold endpoints and categorical settings using catalog keys.
     * ParameterChoices deliberately distinguishes manual endpoints from automatic draws;
     * dependencies such as scanline thickness and the pixel-sort window remain explicit.
     * @param definition effect whose artistic example is requested
     * @param strong whether to select the higher-intensity example
     * @return resolved per-parameter choices for the definition
     */
    private static ParameterChoices createExampleChoices(EffectDefinition<?> definition, boolean strong) {
        var choices = ParameterChoices.preferred();
        if (definition == SCANLINES) {
            var thresholds = new ScanLineThresholds();
            int lineCount = selectBound(thresholds.nominalScanlineCount(), strong);
            return choices
                    .withManual(NOMINAL_SCANLINE_COUNT, lineCount)
                    .withManual(THICKNESS_FRACTION, selectBound(thresholds.thickness(lineCount), strong))
                    .withManual(DARKNESS, selectBound(thresholds.darkness(), strong))
                    .withManual(RANDOMIZE_DARKNESS, true)
                    .withManual(TRANSITION_LINES, true);
        }
        if (definition == NOISE) {
            var thresholds = new NoiseThresholds();
            return choices
                    .withManual(BLOCK_ROW_COUNT, selectBound(thresholds.blockRowCount(), strong))
                    .withManual(BLOCK_ACTIVATION_PROBABILITY, selectBound(thresholds.blockActivationProbability(), strong))
                    .withManual(MAX_BRIGHTNESS_CHANGE, selectBound(thresholds.maxBrightnessChange(), strong))
                    .withManual(ALLOW_COLOR_BLOCKS, false)
                    .withManual(BLEND_STRENGTH, selectBound(thresholds.blendStrength(), strong));
        }
        if (definition == HORIZONTAL_TEAR) {
            var thresholds = new HorizontalTearThresholds();
            return choices
                    .withManual(NOMINAL_BAND_COUNT, selectBound(thresholds.nominalBandCount(), strong))
                    .withManual(TEAR_START_PROBABILITY, selectBound(thresholds.tearStartProbability(), strong))
                    .withManual(MAX_SHIFT_FRACTION, selectBound(thresholds.maxShiftFraction(), strong))
                    .withManual(MAX_TEAR_HEIGHT_FRACTION, selectBound(thresholds.maxTearHeightFraction(), strong))
                    .withManual(DISPLACEMENT_PROFILE, thresholds.preferredDisplacementProfile());
        }
        if (definition == RGB_SPLIT) {
            var thresholds = new RGBSplitThresholds();
            return choices
                    .withManual(SHIFT_FRACTION, selectBound(thresholds.shiftFraction(), strong))
                    .withManual(DIRECTION_DEGREES, 0.0);
        }
        if (definition == DEAD_PIXEL) {
            var thresholds = new DeadPixelThresholds();
            return choices
                    .withManual(PIXEL_DAMAGE_PROBABILITY, selectBound(thresholds.pixelDamageProbability(), strong))
                    .withManual(DAMAGED_ROWS, selectBound(thresholds.damagedRows(), strong))
                    .withManual(DAMAGED_COLUMNS, selectBound(thresholds.damagedColumns(), strong))
                    .withManual(DEAD_PIXEL_COLOR_MODE, thresholds.preferredColorMode());
        }
        if (definition == BLOCK_CORRUPTION) {
            var thresholds = new BlockCorruptionThresholds();
            return choices
                    .withManual(BLOCK_SIZE_FRACTION, selectBound(thresholds.blockSizeFraction(), strong))
                    .withManual(BLOCK_ACTIVATION_PROBABILITY, selectBound(thresholds.blockActivationProbability(), strong))
                    .withManual(MAX_SHIFT_FRACTION, selectBound(thresholds.maxShiftFraction(), strong))
                    .withManual(BLOCK_CORRUPTION_MODE, thresholds.preferredMode());
        }
        if (definition == VHS_ROLL) {
            var thresholds = new VHSRollThresholds();
            return choices
                    .withManual(BAND_HEIGHT_FRACTION, selectBound(thresholds.bandHeightFraction(), strong))
                    .withManual(SHIFT_FRACTION, selectBound(thresholds.shiftFraction(), strong))
                    .withManual(ROLL_CYCLES_PER_SECOND, selectBound(thresholds.frequencyMagnitudeHz(), strong))
                    .withManual(EDGE_SHAPE, thresholds.preferredShape());
        }
        if (definition == JITTER) {
            var thresholds = new JitterThresholds();
            return choices
                    .withManual(MAX_SHIFT_FRACTION, selectBound(thresholds.maxShiftFraction(), strong))
                    .withManual(FREQUENCY_HZ, selectBound(thresholds.frequencyHz(), strong))
                    .withManual(JITTER_MODE, thresholds.preferredMode());
        }
        if (definition == SIGNAL_DROPOUT) {
            var thresholds = new SignalDropoutThresholds();
            return choices
                    .withManual(BAND_HEIGHT_FRACTION, selectBound(thresholds.bandHeightFraction(), strong))
                    .withManual(BAND_ACTIVATION_PROBABILITY, selectBound(thresholds.bandActivationProbability(), strong))
                    .withManual(STRENGTH, selectBound(thresholds.strength(), strong))
                    .withManual(SIGNAL_DROPOUT_MODE, thresholds.preferredMode());
        }
        if (definition == CHROMATIC_SMEAR) {
            var thresholds = new ChromaticSmearThresholds();
            return choices
                    .withManual(LENGTH_FRACTION, selectBound(thresholds.lengthFraction(), strong))
                    .withManual(STRENGTH, selectBound(thresholds.strength(), strong))
                    .withManual(SMEAR_DIRECTION, thresholds.preferredDirection());
        }
        if (definition == PIXEL_SORT) {
            var thresholds = new PixelSortThresholds();
            var window = strong ? thresholds.unrestrictedWindow() : thresholds.narrowWindow();
            return choices
                    .withManual(PIXEL_SORT_AXIS, thresholds.preferredAxis())
                    .withManual(PIXEL_SORT_METRIC, thresholds.preferredMetric())
                    .withManual(PIXEL_SORT_ORDER, thresholds.preferredOrder())
                    .withManual(PIXEL_SORT_BLOCK_SIZE, selectBound(thresholds.blockSizePixels(), strong))
                    .withManual(MINIMUM_LUMA, window.lower())
                    .withManual(MAXIMUM_LUMA, window.upper())
                    .withManual(MAX_RUN_FRACTION, selectBound(thresholds.maxRunFraction(), strong))
                    .withManual(RUN_ACTIVATION_PROBABILITY, selectBound(thresholds.runActivationProbability(), strong));
        }
        if (definition == BIT_DEPTH_REDUCTION) {
            var thresholds = new BitDepthReductionThresholds();
            // Fewer retained bits mean a stronger reduction.
            return choices
                    .withManual(BITS_PER_COMPONENT, selectBound(thresholds.bitsPerComponent(thresholds.preferredMode()), !strong))
                    .withManual(BIT_DEPTH_MODE, thresholds.preferredMode())
                    .withManual(DITHER, thresholds.preferredDither());
        }
        if (definition == CHROMA_SUBSAMPLING) {
            var thresholds = new ChromaSubsamplingThresholds();
            double spacing = selectBound(thresholds.activeSpacingFraction(), strong);
            return choices
                    .withManual(HORIZONTAL_SPACING_FRACTION, spacing)
                    .withManual(VERTICAL_SPACING_FRACTION, spacing)
                    .withManual(STRENGTH, selectBound(thresholds.strength(), strong))
                    .withManual(CHROMA_MODE, thresholds.preferredMode());
        }
        if (definition == WAVE_DISTORTION) {
            var thresholds = new WaveDistortionThresholds();
            return choices
                    .withManual(AMPLITUDE_FRACTION, selectBound(thresholds.amplitudeFraction(), strong))
                    .withManual(SPATIAL_CYCLES, selectBound(thresholds.spatialCycles(), strong))
                    .withManual(TEMPORAL_FREQUENCY_HZ, selectBound(thresholds.frequencyMagnitudeHz(), strong))
                    .withManual(WAVE_AXIS, thresholds.preferredAxis())
                    .withManual(WAVE_EDGE_BEHAVIOR, thresholds.preferredEdgeBehavior());
        }
        if (definition == COMPRESSION_ARTIFACT) {
            var thresholds = new CompressionArtifactThresholds();
            return choices
                    .withManual(BLOCK_SIZE_FRACTION, selectBound(thresholds.blockSizeFraction(), strong))
                    .withManual(SEVERITY, selectBound(thresholds.severity(), strong))
                    .withManual(COMPRESSION_MODE, thresholds.preferredMode());
        }
        throw new IllegalArgumentException("No representative artistic example for " + definition.getName());
    }

    /** Selects the lower or upper approved continuous bound.
     * @param range threshold range
     * @param upper whether the upper bound is wanted
     * @return selected bound
     */
    private static double selectBound(DoubleRange range, boolean upper) {
        return upper ? range.maximum() : range.minimum();
    }

    /** Selects the lower or upper approved integer bound.
     * @param range threshold range
     * @param upper whether the upper bound is wanted
     * @return selected bound
     */
    private static int selectBound(IntRange range, boolean upper) {
        return upper ? range.maximum() : range.minimum();
    }
}
