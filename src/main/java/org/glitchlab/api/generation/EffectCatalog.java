package org.glitchlab.api.generation;

import java.util.List;
import java.util.Random;
import org.glitchlab.api.generation.ParameterChoices.Key;
import org.glitchlab.api.generation.ParameterChoices.Mode;
import org.glitchlab.effects.*;
import org.glitchlab.api.morph.VoronoiMorphEffect;
import org.glitchlab.thresholds.*;

/**
 * Built-in frame-effect catalog. Explicit typed rules connect approved thresholds or
 * required manual choices to validated renderer parameters; no temporal or filesystem policy.
 * Shared keys represent corresponding settings with the same Java value type.
 * The effect determines the precise interpretation of a normalized fraction.
 */
public final class EffectCatalog {
    /** Horizontal bit in ParameterSampler.sampleNonemptyAxisMask(). */
    private static final int HORIZONTAL_AXIS_MASK = 1;
    /** Vertical bit in ParameterSampler.sampleNonemptyAxisMask(). */
    private static final int VERTICAL_AXIS_MASK = 2;

    /**
     * Utility class; all definitions are immutable shared instances.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     */
    private EffectCatalog() { }

    // Keys are declared before the definitions so their identity is stable.
    /** Typed selection key for block row count. */
    public static final Key<Integer> BLOCK_ROW_COUNT = new Key<>("block row count", Integer.class);
    /** Typed selection key for block activation probability. */
    public static final Key<Double> BLOCK_ACTIVATION_PROBABILITY =
            new Key<>("block activation probability", Double.class);
    /** Typed selection key for max brightness change. */
    public static final Key<Double> MAX_BRIGHTNESS_CHANGE = new Key<>("max brightness change", Double.class);
    /** Typed selection key for allow color blocks. */
    public static final Key<Boolean> ALLOW_COLOR_BLOCKS = new Key<>("allow color blocks", Boolean.class);
    /** Typed selection key for blend strength. */
    public static final Key<Double> BLEND_STRENGTH = new Key<>("blend strength", Double.class);
    /** Typed selection key for nominal band count. */
    public static final Key<Integer> NOMINAL_BAND_COUNT = new Key<>("nominal band count", Integer.class);
    /** Typed selection key for tear start probability. */
    public static final Key<Double> TEAR_START_PROBABILITY = new Key<>("tear start probability", Double.class);
    /** Typed selection key for max shift fraction. */
    public static final Key<Double> MAX_SHIFT_FRACTION = new Key<>("max shift fraction", Double.class);
    /** Typed selection key for max tear height fraction. */
    public static final Key<Double> MAX_TEAR_HEIGHT_FRACTION = new Key<>("max tear height fraction", Double.class);
    /** Typed selection key for displacement profile. */
    public static final Key<HorizontalTearEffect.DisplacementProfile> DISPLACEMENT_PROFILE =
            new Key<>("displacement profile", HorizontalTearEffect.DisplacementProfile.class);
    /** Typed selection key for shift fraction. */
    public static final Key<Double> SHIFT_FRACTION = new Key<>("shift fraction", Double.class);
    /** Typed selection key for direction degrees. */
    public static final Key<Double> DIRECTION_DEGREES = new Key<>("direction degrees", Double.class);
    /** Typed selection key for pixel damage probability. */
    public static final Key<Double> PIXEL_DAMAGE_PROBABILITY = new Key<>("pixel damage probability", Double.class);
    /** Typed selection key for damaged rows. */
    public static final Key<Integer> DAMAGED_ROWS = new Key<>("damaged rows", Integer.class);
    /** Typed selection key for damaged columns. */
    public static final Key<Integer> DAMAGED_COLUMNS = new Key<>("damaged columns", Integer.class);
    /** Typed selection key for dead pixel color mode. */
    public static final Key<DeadPixelEffect.ColorMode> DEAD_PIXEL_COLOR_MODE =
            new Key<>("dead pixel color mode", DeadPixelEffect.ColorMode.class);
    /** Typed selection key for block size fraction. */
    public static final Key<Double> BLOCK_SIZE_FRACTION = new Key<>("block size fraction", Double.class);
    /** Typed selection key for block corruption mode. */
    public static final Key<BlockCorruptionEffect.Mode> BLOCK_CORRUPTION_MODE =
            new Key<>("block corruption mode", BlockCorruptionEffect.Mode.class);
    /** Typed selection key for band height fraction. */
    public static final Key<Double> BAND_HEIGHT_FRACTION = new Key<>("band height fraction", Double.class);
    /** Typed selection key for roll cycles per second. */
    public static final Key<Double> ROLL_CYCLES_PER_SECOND = new Key<>("roll cycles per second", Double.class);
    /** Typed selection key for edge shape. */
    public static final Key<VHSRollEffect.EdgeShape> EDGE_SHAPE =
            new Key<>("edge shape", VHSRollEffect.EdgeShape.class);
    /** Typed selection key for frequency Hz. */
    public static final Key<Double> FREQUENCY_HZ = new Key<>("frequency Hz", Double.class);
    /** Typed selection key for jitter mode. */
    public static final Key<JitterEffect.Mode> JITTER_MODE = new Key<>("jitter mode", JitterEffect.Mode.class);
    /** Typed selection key for band activation probability. */
    public static final Key<Double> BAND_ACTIVATION_PROBABILITY =
            new Key<>("band activation probability", Double.class);
    /** Typed selection key for strength. */
    public static final Key<Double> STRENGTH = new Key<>("strength", Double.class);
    /** Typed selection key for signal dropout mode. */
    public static final Key<SignalDropoutEffect.Mode> SIGNAL_DROPOUT_MODE =
            new Key<>("signal dropout mode", SignalDropoutEffect.Mode.class);
    /** Typed selection key for length fraction. */
    public static final Key<Double> LENGTH_FRACTION = new Key<>("length fraction", Double.class);
    /** Typed selection key for smear direction. */
    public static final Key<ChromaticSmearEffect.Direction> SMEAR_DIRECTION =
            new Key<>("smear direction", ChromaticSmearEffect.Direction.class);
    /** Typed selection key for amplitude fraction. */
    public static final Key<Double> AMPLITUDE_FRACTION = new Key<>("amplitude fraction", Double.class);
    /** Typed selection key for spatial cycles. */
    public static final Key<Double> SPATIAL_CYCLES = new Key<>("spatial cycles", Double.class);
    /** Typed selection key for temporal frequency Hz. */
    public static final Key<Double> TEMPORAL_FREQUENCY_HZ = new Key<>("temporal frequency Hz", Double.class);
    /** Typed selection key for wave axis. */
    public static final Key<WaveDistortionEffect.Axis> WAVE_AXIS =
            new Key<>("wave axis", WaveDistortionEffect.Axis.class);
    /** Typed selection key for wave edge behavior. */
    public static final Key<WaveDistortionEffect.EdgeBehavior> WAVE_EDGE_BEHAVIOR =
            new Key<>("wave edge behavior", WaveDistortionEffect.EdgeBehavior.class);
    /** Typed selection key for severity. */
    public static final Key<Double> SEVERITY = new Key<>("severity", Double.class);
    /** Typed selection key for compression mode. */
    public static final Key<CompressionArtifactEffect.Mode> COMPRESSION_MODE =
            new Key<>("compression mode", CompressionArtifactEffect.Mode.class);
    /** Typed selection key for nominal scanline count. */
    public static final Key<Integer> NOMINAL_SCANLINE_COUNT = new Key<>("nominal scanline count", Integer.class);
    /** Typed selection key for thickness fraction. */
    public static final Key<Double> THICKNESS_FRACTION = new Key<>("thickness fraction", Double.class);
    /** Typed selection key for darkness. */
    public static final Key<Double> DARKNESS = new Key<>("darkness", Double.class);
    /** Typed selection key for randomize darkness. */
    public static final Key<Boolean> RANDOMIZE_DARKNESS = new Key<>("randomize darkness", Boolean.class);
    /** Typed selection key for transition lines. */
    public static final Key<Boolean> TRANSITION_LINES = new Key<>("transition lines", Boolean.class);
    /** Typed selection key for bit depth mode. */
    public static final Key<BitDepthReductionEffect.Mode> BIT_DEPTH_MODE =
            new Key<>("bit depth mode", BitDepthReductionEffect.Mode.class);
    /** Typed selection key for bits per component. */
    public static final Key<Integer> BITS_PER_COMPONENT = new Key<>("bits per component", Integer.class);
    /** Typed selection key for dither. */
    public static final Key<Boolean> DITHER = new Key<>("dither", Boolean.class);
    /** Typed selection key for square sorting block side length in pixels. */
    public static final Key<Integer> PIXEL_SORT_BLOCK_SIZE = new Key<>("pixel sort block size", Integer.class);
    /** Typed selection key for pixel sort axis. */
    public static final Key<PixelSortEffect.Axis> PIXEL_SORT_AXIS =
            new Key<>("pixel sort axis", PixelSortEffect.Axis.class);
    /** Typed selection key for pixel sort metric. */
    public static final Key<PixelSortEffect.Metric> PIXEL_SORT_METRIC =
            new Key<>("pixel sort metric", PixelSortEffect.Metric.class);
    /** Typed selection key for pixel sort order. */
    public static final Key<PixelSortEffect.Order> PIXEL_SORT_ORDER =
            new Key<>("pixel sort order", PixelSortEffect.Order.class);
    /** Typed selection key for minimum luma. */
    public static final Key<Double> MINIMUM_LUMA = new Key<>("minimum luma", Double.class);
    /** Typed selection key for maximum luma. */
    public static final Key<Double> MAXIMUM_LUMA = new Key<>("maximum luma", Double.class);
    /** Typed selection key for max run fraction. */
    public static final Key<Double> MAX_RUN_FRACTION = new Key<>("max run fraction", Double.class);
    /** Typed selection key for run activation probability. */
    public static final Key<Double> RUN_ACTIVATION_PROBABILITY =
            new Key<>("run activation probability", Double.class);
    /** Typed selection key for horizontal spacing fraction. */
    public static final Key<Double> HORIZONTAL_SPACING_FRACTION =
            new Key<>("horizontal spacing fraction", Double.class);
    /** Typed selection key for vertical spacing fraction. */
    public static final Key<Double> VERTICAL_SPACING_FRACTION =
            new Key<>("vertical spacing fraction", Double.class);
    /** Typed selection key for chroma mode. */
    public static final Key<ChromaSubsamplingEffect.Mode> CHROMA_MODE =
            new Key<>("chroma mode", ChromaSubsamplingEffect.Mode.class);

    /** Explicit reference and preparation settings for a composed morph. */
    public static final Key<VoronoiMorphEffect.MorphConfiguration> MORPH_CONFIGURATION =
            new Key<>("morph configuration", VoronoiMorphEffect.MorphConfiguration.class);
    /** Explicit normalized progress through the prepared physical trajectory. */
    public static final Key<Double> MORPH_PROGRESS = new Key<>("morph progress", Double.class);

    /** Typed definition of ScanLines. */
    public static final EffectDefinition<ScanLineEffect.Parameters> SCANLINES =
            new EffectDefinition<>("ScanLines", ScanLineEffect.Parameters.class,
                    new ScanLineEffect(), EffectCatalog::resolveScanLineParameters,
                    List.of(NOMINAL_SCANLINE_COUNT, THICKNESS_FRACTION, DARKNESS, RANDOMIZE_DARKNESS, TRANSITION_LINES));

    /**
     * Resolves the nominal line count before thickness because the approved thickness
     * range depends on the count. A manual count still selects the applicable range
     * when thickness is automatic; manual thickness is validated by the renderer's
     * parameter record rather than clamped to that artistic range.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param resolver resolver holding the selected modes and shared random stream
     * @return validated renderer parameters
     */
    private static ScanLineEffect.Parameters resolveScanLineParameters(ParameterResolver resolver) {
        var thresholds = new ScanLineThresholds();
        int lineCount = resolver.resolveParameterValue(NOMINAL_SCANLINE_COUNT,
                sampler -> sampler.sampleInteger(thresholds.nominalScanlineCount()));
        return new ScanLineEffect.Parameters(lineCount,
                resolver.resolveParameterValue(THICKNESS_FRACTION,
                        sampler -> sampler.sampleDouble(thresholds.thickness(lineCount))),
                resolver.resolveParameterValue(DARKNESS,
                        sampler -> sampler.sampleDouble(thresholds.darkness())),
                resolver.resolveParameterValue(RANDOMIZE_DARKNESS,
                        sampler -> sampler.sampleBoolean(thresholds.randomizeDarkness(),
                                thresholds.defaultRandomizeDarkness())),
                resolver.resolveParameterValue(TRANSITION_LINES,
                        sampler -> sampler.sampleBoolean(thresholds.transitionLines(),
                                thresholds.defaultTransitionLines())));
    }

    /** Typed definition of Noise. */
    public static final EffectDefinition<NoiseEffect.Parameters> NOISE =
            new EffectDefinition<>("Noise", NoiseEffect.Parameters.class,
                    new NoiseEffect(), EffectCatalog::resolveNoiseParameters,
                    List.of(BLOCK_ROW_COUNT, BLOCK_ACTIVATION_PROBABILITY, MAX_BRIGHTNESS_CHANGE,
                            ALLOW_COLOR_BLOCKS, BLEND_STRENGTH));

    /**
     * Resolves Noise settings in dependency and established draw order.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param resolver resolver holding the selected modes and shared random stream
     * @return validated renderer parameters
     */
    private static NoiseEffect.Parameters resolveNoiseParameters(ParameterResolver resolver) {
        var thresholds = new NoiseThresholds();
        return new NoiseEffect.Parameters(
                resolver.resolveParameterValue(BLOCK_ROW_COUNT,
                        sampler -> sampler.sampleInteger(thresholds.blockRowCount())),
                resolver.resolveParameterValue(BLOCK_ACTIVATION_PROBABILITY,
                        sampler -> sampler.sampleDouble(thresholds.blockActivationProbability())),
                resolver.resolveParameterValue(MAX_BRIGHTNESS_CHANGE,
                        sampler -> sampler.sampleDouble(thresholds.maxBrightnessChange())),
                resolver.resolveParameterValue(ALLOW_COLOR_BLOCKS,
                        sampler -> sampler.sampleBoolean(thresholds.allowColorBlocks(),
                                thresholds.defaultAllowColorBlocks())),
                resolver.resolveParameterValue(BLEND_STRENGTH,
                        sampler -> sampler.sampleDouble(thresholds.blendStrength())));
    }

    /** Typed definition of HorizontalTear. */
    public static final EffectDefinition<HorizontalTearEffect.Parameters> HORIZONTAL_TEAR =
            new EffectDefinition<>("HorizontalTear", HorizontalTearEffect.Parameters.class,
                    new HorizontalTearEffect(), EffectCatalog::resolveHorizontalTearParameters,
                    List.of(NOMINAL_BAND_COUNT, TEAR_START_PROBABILITY, MAX_SHIFT_FRACTION,
                            MAX_TEAR_HEIGHT_FRACTION, DISPLACEMENT_PROFILE));

    /**
     * Resolves HorizontalTear settings in dependency and established draw order.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param resolver resolver holding the selected modes and shared random stream
     * @return validated renderer parameters
     */
    private static HorizontalTearEffect.Parameters resolveHorizontalTearParameters(ParameterResolver resolver) {
        var thresholds = new HorizontalTearThresholds();
        return new HorizontalTearEffect.Parameters(
                resolver.resolveParameterValue(NOMINAL_BAND_COUNT,
                        sampler -> sampler.sampleInteger(thresholds.nominalBandCount())),
                resolver.resolveParameterValue(TEAR_START_PROBABILITY,
                        sampler -> sampler.sampleDouble(thresholds.tearStartProbability())),
                resolver.resolveParameterValue(MAX_SHIFT_FRACTION,
                        sampler -> sampler.sampleDouble(thresholds.maxShiftFraction())),
                resolver.resolveParameterValue(MAX_TEAR_HEIGHT_FRACTION,
                        sampler -> sampler.sampleDouble(thresholds.maxTearHeightFraction())),
                resolver.resolveParameterValue(DISPLACEMENT_PROFILE,
                        sampler -> sampler.usesExactPreferredValues() ? thresholds.preferredDisplacementProfile()
                        : thresholds.randomDisplacementProfiles().get(sampler.sampleEqualProbabilityBoolean(true) ? 0 : 1)));
    }

    /** Typed definition of RGBSplit. */
    public static final EffectDefinition<RGBSplitEffect.Parameters> RGB_SPLIT =
            new EffectDefinition<>("RGBSplit", RGBSplitEffect.Parameters.class,
                    new RGBSplitEffect(), EffectCatalog::resolveRGBSplitParameters,
                    List.of(SHIFT_FRACTION, DIRECTION_DEGREES));

    /**
     * Resolves RGBSplit settings in dependency and established draw order.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param resolver resolver holding the selected modes and shared random stream
     * @return validated renderer parameters
     */
    private static RGBSplitEffect.Parameters resolveRGBSplitParameters(ParameterResolver resolver) {
        var thresholds = new RGBSplitThresholds();
        return new RGBSplitEffect.Parameters(
                resolver.resolveParameterValue(SHIFT_FRACTION,
                        sampler -> sampler.sampleDouble(thresholds.shiftFraction())),
                resolver.resolveParameterValue(DIRECTION_DEGREES,
                        sampler -> sampler.sampleCircularAngle(thresholds.directionDegrees())));
    }

    /** Typed definition of DeadPixel. */
    public static final EffectDefinition<DeadPixelEffect.Parameters> DEAD_PIXEL =
            new EffectDefinition<>("DeadPixel", DeadPixelEffect.Parameters.class,
                    new DeadPixelEffect(), EffectCatalog::resolveDeadPixelParameters,
                    List.of(PIXEL_DAMAGE_PROBABILITY, DAMAGED_ROWS, DAMAGED_COLUMNS, DEAD_PIXEL_COLOR_MODE));

    /**
     * Resolves DeadPixel settings in dependency and established draw order.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param resolver resolver holding the selected modes and shared random stream
     * @return validated renderer parameters
     */
    private static DeadPixelEffect.Parameters resolveDeadPixelParameters(ParameterResolver resolver) {
        var thresholds = new DeadPixelThresholds();
        return new DeadPixelEffect.Parameters(
                resolver.resolveParameterValue(PIXEL_DAMAGE_PROBABILITY,
                        sampler -> sampler.sampleDouble(thresholds.pixelDamageProbability())),
                resolver.resolveParameterValue(DAMAGED_ROWS,
                        sampler -> sampler.sampleInteger(thresholds.damagedRows())),
                resolver.resolveParameterValue(DAMAGED_COLUMNS,
                        sampler -> sampler.sampleInteger(thresholds.damagedColumns())),
                resolver.resolveParameterValue(DEAD_PIXEL_COLOR_MODE,
                        sampler -> sampler.sampleCategory(thresholds.preferredColorMode(),
                                DeadPixelEffect.ColorMode.values())));
    }

    /** Typed definition of BlockCorruption. */
    public static final EffectDefinition<BlockCorruptionEffect.Parameters> BLOCK_CORRUPTION =
            new EffectDefinition<>("BlockCorruption", BlockCorruptionEffect.Parameters.class,
                    new BlockCorruptionEffect(), EffectCatalog::resolveBlockCorruptionParameters,
                    List.of(BLOCK_SIZE_FRACTION, BLOCK_ACTIVATION_PROBABILITY, MAX_SHIFT_FRACTION,
                            BLOCK_CORRUPTION_MODE));

    /**
     * Resolves BlockCorruption settings in dependency and established draw order.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param resolver resolver holding the selected modes and shared random stream
     * @return validated renderer parameters
     */
    private static BlockCorruptionEffect.Parameters resolveBlockCorruptionParameters(ParameterResolver resolver) {
        var thresholds = new BlockCorruptionThresholds();
        return new BlockCorruptionEffect.Parameters(
                resolver.resolveParameterValue(BLOCK_SIZE_FRACTION,
                        sampler -> sampler.sampleDouble(thresholds.blockSizeFraction())),
                resolver.resolveParameterValue(BLOCK_ACTIVATION_PROBABILITY,
                        sampler -> sampler.sampleDouble(thresholds.blockActivationProbability())),
                resolver.resolveParameterValue(MAX_SHIFT_FRACTION,
                        sampler -> sampler.sampleDouble(thresholds.maxShiftFraction())),
                resolver.resolveParameterValue(BLOCK_CORRUPTION_MODE,
                        sampler -> sampler.sampleCategory(thresholds.preferredMode(),
                                BlockCorruptionEffect.Mode.values())));
    }

    /** Typed definition of VHSRoll. */
    public static final EffectDefinition<VHSRollEffect.Parameters> VHS_ROLL =
            new EffectDefinition<>("VHSRoll", VHSRollEffect.Parameters.class,
                    new VHSRollEffect(), EffectCatalog::resolveVHSRollParameters,
                    List.of(BAND_HEIGHT_FRACTION, SHIFT_FRACTION, ROLL_CYCLES_PER_SECOND, EDGE_SHAPE));

    /**
     * Resolves VHSRoll settings in dependency and established draw order.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param resolver resolver holding the selected modes and shared random stream
     * @return validated renderer parameters
     */
    private static VHSRollEffect.Parameters resolveVHSRollParameters(ParameterResolver resolver) {
        var thresholds = new VHSRollThresholds();
        return new VHSRollEffect.Parameters(
                resolver.resolveParameterValue(BAND_HEIGHT_FRACTION,
                        sampler -> sampler.sampleDouble(thresholds.bandHeightFraction())),
                resolver.resolveParameterValue(SHIFT_FRACTION,
                        sampler -> sampler.sampleDouble(thresholds.shiftFraction())),
                resolver.resolveParameterValue(ROLL_CYCLES_PER_SECOND,
                        sampler -> sampler.sampleSignedMagnitude(thresholds.frequencyMagnitudeHz())),
                resolver.resolveParameterValue(EDGE_SHAPE,
                        sampler -> sampler.sampleCategory(thresholds.preferredShape(),
                                VHSRollEffect.EdgeShape.values())));
    }

    /** Typed definition of Jitter. */
    public static final EffectDefinition<JitterEffect.Parameters> JITTER =
            new EffectDefinition<>("Jitter", JitterEffect.Parameters.class,
                    new JitterEffect(), EffectCatalog::resolveJitterParameters,
                    List.of(MAX_SHIFT_FRACTION, FREQUENCY_HZ, JITTER_MODE));

    /**
     * Resolves Jitter settings in dependency and established draw order.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param resolver resolver holding the selected modes and shared random stream
     * @return validated renderer parameters
     */
    private static JitterEffect.Parameters resolveJitterParameters(ParameterResolver resolver) {
        var thresholds = new JitterThresholds();
        return new JitterEffect.Parameters(
                resolver.resolveParameterValue(MAX_SHIFT_FRACTION,
                        sampler -> sampler.sampleDouble(thresholds.maxShiftFraction())),
                resolver.resolveParameterValue(FREQUENCY_HZ,
                        sampler -> sampler.sampleDouble(thresholds.frequencyHz())),
                resolver.resolveParameterValue(JITTER_MODE,
                        sampler -> sampler.sampleCategory(thresholds.preferredMode(),
                                JitterEffect.Mode.values())));
    }

    /** Typed definition of SignalDropout. */
    public static final EffectDefinition<SignalDropoutEffect.Parameters> SIGNAL_DROPOUT =
            new EffectDefinition<>("SignalDropout", SignalDropoutEffect.Parameters.class,
                    new SignalDropoutEffect(), EffectCatalog::resolveSignalDropoutParameters,
                    List.of(BAND_HEIGHT_FRACTION, BAND_ACTIVATION_PROBABILITY, STRENGTH, SIGNAL_DROPOUT_MODE));

    /**
     * Resolves SignalDropout settings in dependency and established draw order.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param resolver resolver holding the selected modes and shared random stream
     * @return validated renderer parameters
     */
    private static SignalDropoutEffect.Parameters resolveSignalDropoutParameters(ParameterResolver resolver) {
        var thresholds = new SignalDropoutThresholds();
        return new SignalDropoutEffect.Parameters(
                resolver.resolveParameterValue(BAND_HEIGHT_FRACTION,
                        sampler -> sampler.sampleDouble(thresholds.bandHeightFraction())),
                resolver.resolveParameterValue(BAND_ACTIVATION_PROBABILITY,
                        sampler -> sampler.sampleDouble(thresholds.bandActivationProbability())),
                resolver.resolveParameterValue(STRENGTH,
                        sampler -> sampler.sampleDouble(thresholds.strength())),
                resolver.resolveParameterValue(SIGNAL_DROPOUT_MODE,
                        sampler -> sampler.sampleCategory(thresholds.preferredMode(),
                                SignalDropoutEffect.Mode.values())));
    }

    /** Typed definition of ChromaticSmear. */
    public static final EffectDefinition<ChromaticSmearEffect.Parameters> CHROMATIC_SMEAR =
            new EffectDefinition<>("ChromaticSmear", ChromaticSmearEffect.Parameters.class,
                    new ChromaticSmearEffect(), EffectCatalog::resolveChromaticSmearParameters,
                    List.of(LENGTH_FRACTION, STRENGTH, SMEAR_DIRECTION));

    /**
     * Resolves ChromaticSmear settings in dependency and established draw order.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param resolver resolver holding the selected modes and shared random stream
     * @return validated renderer parameters
     */
    private static ChromaticSmearEffect.Parameters resolveChromaticSmearParameters(ParameterResolver resolver) {
        var thresholds = new ChromaticSmearThresholds();
        return new ChromaticSmearEffect.Parameters(
                resolver.resolveParameterValue(LENGTH_FRACTION,
                        sampler -> sampler.sampleDouble(thresholds.lengthFraction())),
                resolver.resolveParameterValue(STRENGTH,
                        sampler -> sampler.sampleDouble(thresholds.strength())),
                resolver.resolveParameterValue(SMEAR_DIRECTION,
                        sampler -> sampler.sampleCategory(thresholds.preferredDirection(),
                                ChromaticSmearEffect.Direction.values())));
    }

    /** Typed definition of PixelSort. */
    public static final EffectDefinition<PixelSortEffect.Parameters> PIXEL_SORT =
            new EffectDefinition<>("PixelSort", PixelSortEffect.Parameters.class,
                    new PixelSortEffect(), EffectCatalog::resolvePixelSortParameters,
                    List.of(PIXEL_SORT_AXIS, PIXEL_SORT_METRIC, PIXEL_SORT_ORDER, MINIMUM_LUMA,
                            MAXIMUM_LUMA, MAX_RUN_FRACTION, RUN_ACTIVATION_PROBABILITY, PIXEL_SORT_BLOCK_SIZE));

    /**
     * Resolves axis, metric and order before the eligible luma window. When both
     * endpoints use the same automatic mode, sampling the lower endpoint determines
     * the upper endpoint by symmetry. Different modes or two manual endpoints
     * retain their independently resolved values; the constructor rejects reversed limits.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param resolver resolver holding the selected modes and shared random stream
     * @return validated renderer parameters
     */
    private static PixelSortEffect.Parameters resolvePixelSortParameters(ParameterResolver resolver) {
        var thresholds = new PixelSortThresholds();
        var axis = resolver.resolveParameterValue(PIXEL_SORT_AXIS,
                sampler -> sampler.sampleCategory(thresholds.preferredAxis(), PixelSortEffect.Axis.values()));
        var metric = resolver.resolveParameterValue(PIXEL_SORT_METRIC,
                sampler -> sampler.sampleCategory(thresholds.preferredMetric(),
                        PixelSortEffect.Metric.values()));
        var order = resolver.resolveParameterValue(PIXEL_SORT_ORDER,
                sampler -> sampler.sampleCategory(thresholds.preferredOrder(), PixelSortEffect.Order.values()));
        var lowerRange = thresholds.minimumLuma();
        var upperRange = thresholds.maximumLuma();
        Mode lowerMode = resolver.resolveSelectionMode(MINIMUM_LUMA);
        Mode upperMode = resolver.resolveSelectionMode(MAXIMUM_LUMA);
        double lower = resolver.resolveParameterValue(MINIMUM_LUMA,
                sampler -> sampler.sampleDouble(lowerRange));
        // Matching automatic modes preserve the established symmetric window and
        // consume only one endpoint draw. Mixed modes resolve the upper endpoint
        // separately; a manual value is never silently changed.
        double upper = lowerMode == upperMode && lowerMode != Mode.MANUAL
                ? 1 - lower
                : resolver.resolveParameterValue(MAXIMUM_LUMA,
                        sampler -> sampler.sampleDouble(upperRange));
        return new PixelSortEffect.Parameters(axis, metric, order, lower, upper,
                resolver.resolveParameterValue(MAX_RUN_FRACTION,
                        sampler -> sampler.sampleDouble(thresholds.maxRunFraction())),
                resolver.resolveParameterValue(RUN_ACTIVATION_PROBABILITY,
                        sampler -> sampler.sampleDouble(thresholds.runActivationProbability())),
                resolver.resolveParameterValue(PIXEL_SORT_BLOCK_SIZE,
                        sampler -> sampler.sampleInteger(thresholds.blockSizePixels())));
    }

    /** Typed definition of BitDepthReduction. */
    public static final EffectDefinition<BitDepthReductionEffect.Parameters> BIT_DEPTH_REDUCTION =
            new EffectDefinition<>("BitDepthReduction", BitDepthReductionEffect.Parameters.class,
                    new BitDepthReductionEffect(), EffectCatalog::resolveBitDepthReductionParameters,
                    List.of(BIT_DEPTH_MODE, BITS_PER_COMPONENT, DITHER));

    /**
     * Resolves the color mode before the component bit depth. RGB and luma have
     * distinct approved bit-depth ranges; even a manually chosen mode determines
     * the range for an automatically selected depth. Explicit bit depths retain
     * their technical validation rather than being clamped to artistic bounds.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param resolver resolver holding the selected modes and shared random stream
     * @return validated renderer parameters
     */
    private static BitDepthReductionEffect.Parameters resolveBitDepthReductionParameters(ParameterResolver resolver) {
        var thresholds = new BitDepthReductionThresholds();
        var mode = resolver.resolveParameterValue(BIT_DEPTH_MODE,
                sampler -> sampler.sampleCategory(thresholds.preferredMode(),
                        BitDepthReductionEffect.Mode.values()));
        int bitsPerComponent = resolver.resolveParameterValue(BITS_PER_COMPONENT,
                sampler -> sampler.sampleInteger(thresholds.bitsPerComponent(mode)));
        boolean dither = resolver.resolveParameterValue(DITHER,
                sampler -> sampler.samplePreferredBoolean(thresholds.preferredDither()));
        return new BitDepthReductionEffect.Parameters(bitsPerComponent, mode, dither);
    }

    /** Typed definition of ChromaSubsampling. */
    public static final EffectDefinition<ChromaSubsamplingEffect.Parameters> CHROMA_SUBSAMPLING =
            new EffectDefinition<>("ChromaSubsampling", ChromaSubsamplingEffect.Parameters.class,
                    new ChromaSubsamplingEffect(), EffectCatalog::resolveChromaSubsamplingParameters,
                    List.of(HORIZONTAL_SPACING_FRACTION, VERTICAL_SPACING_FRACTION, STRENGTH, CHROMA_MODE));

    /**
     * Resolves axis participation before spacing. With two random axes, the three
     * nonempty axis masks are equally likely. When only one axis is random,
     * condition that selection on the fixed axis: an inactive fixed axis forces
     * the random axis to be active. With no random axes, preserve both choices.
     * Only active automatic axes sample a nonzero spacing.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param resolver resolver holding the selected modes and shared random stream
     * @return validated renderer parameters
     */
    private static ChromaSubsamplingEffect.Parameters resolveChromaSubsamplingParameters(ParameterResolver resolver) {
        var thresholds = new ChromaSubsamplingThresholds();
        Mode horizontalMode = resolver.resolveSelectionMode(HORIZONTAL_SPACING_FRACTION);
        Mode verticalMode = resolver.resolveSelectionMode(VERTICAL_SPACING_FRACTION);
        boolean horizontalActive;
        boolean verticalActive;
        if (horizontalMode == Mode.RANDOM && verticalMode == Mode.RANDOM) {
            // Horizontal only, vertical only or both: one uniform draw, never neither.
            int axisMask = resolver.getRandomSampler().sampleNonemptyAxisMask();
            horizontalActive = (axisMask & HORIZONTAL_AXIS_MASK) != 0;
            verticalActive = (axisMask & VERTICAL_AXIS_MASK) != 0;
        } else {
            // A fixed axis is preferred or manual; do not draw its participation.
            // A random axis must be active if its fixed counterpart is inactive.
            horizontalActive = horizontalMode == Mode.RANDOM
                    ? sampleAxisActivation(resolver, VERTICAL_SPACING_FRACTION, verticalMode)
                    : isFixedAxisActive(resolver, HORIZONTAL_SPACING_FRACTION, horizontalMode);
            verticalActive = verticalMode == Mode.RANDOM
                    ? sampleAxisActivation(resolver, HORIZONTAL_SPACING_FRACTION, horizontalMode)
                    : isFixedAxisActive(resolver, VERTICAL_SPACING_FRACTION, verticalMode);
        }
        double horizontal = resolver.resolveParameterValue(HORIZONTAL_SPACING_FRACTION,
                sampler -> horizontalActive ? sampler.sampleDouble(thresholds.activeSpacingFraction()) : 0.0);
        double vertical = resolver.resolveParameterValue(VERTICAL_SPACING_FRACTION,
                sampler -> verticalActive ? sampler.sampleDouble(thresholds.activeSpacingFraction()) : 0.0);
        return new ChromaSubsamplingEffect.Parameters(horizontal, vertical,
                resolver.resolveParameterValue(STRENGTH,
                        sampler -> sampler.sampleDouble(thresholds.strength())),
                resolver.resolveParameterValue(CHROMA_MODE,
                        sampler -> sampler.sampleCategory(thresholds.preferredMode(),
                                ChromaSubsamplingEffect.Mode.values())));
    }

    /** Typed definition of WaveDistortion. */
    public static final EffectDefinition<WaveDistortionEffect.Parameters> WAVE_DISTORTION =
            new EffectDefinition<>("WaveDistortion", WaveDistortionEffect.Parameters.class,
                    new WaveDistortionEffect(), EffectCatalog::resolveWaveDistortionParameters,
                    List.of(AMPLITUDE_FRACTION, SPATIAL_CYCLES, TEMPORAL_FREQUENCY_HZ, WAVE_AXIS,
                            WAVE_EDGE_BEHAVIOR));

    /**
     * Resolves WaveDistortion settings in dependency and established draw order.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param resolver resolver holding the selected modes and shared random stream
     * @return validated renderer parameters
     */
    private static WaveDistortionEffect.Parameters resolveWaveDistortionParameters(ParameterResolver resolver) {
        var thresholds = new WaveDistortionThresholds();
        return new WaveDistortionEffect.Parameters(
                resolver.resolveParameterValue(AMPLITUDE_FRACTION,
                        sampler -> sampler.sampleDouble(thresholds.amplitudeFraction())),
                resolver.resolveParameterValue(SPATIAL_CYCLES,
                        sampler -> sampler.sampleDouble(thresholds.spatialCycles())),
                resolver.resolveParameterValue(TEMPORAL_FREQUENCY_HZ,
                        sampler -> sampler.sampleSignedMagnitude(thresholds.frequencyMagnitudeHz())),
                resolver.resolveParameterValue(WAVE_AXIS,
                        sampler -> sampler.sampleCategory(thresholds.preferredAxis(),
                                WaveDistortionEffect.Axis.values())),
                resolver.resolveParameterValue(WAVE_EDGE_BEHAVIOR,
                        sampler -> sampler.sampleCategory(thresholds.preferredEdgeBehavior(),
                                WaveDistortionEffect.EdgeBehavior.values())));
    }

    /** Typed definition of CompressionArtifact. */
    public static final EffectDefinition<CompressionArtifactEffect.Parameters> COMPRESSION_ARTIFACT =
            new EffectDefinition<>("CompressionArtifact", CompressionArtifactEffect.Parameters.class,
                    new CompressionArtifactEffect(), EffectCatalog::resolveCompressionArtifactParameters,
                    List.of(BLOCK_SIZE_FRACTION, SEVERITY, COMPRESSION_MODE));

    /**
     * Resolves CompressionArtifact settings in dependency and established draw order.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param resolver resolver holding the selected modes and shared random stream
     * @return validated renderer parameters
     */
    private static CompressionArtifactEffect.Parameters resolveCompressionArtifactParameters(ParameterResolver resolver) {
        var thresholds = new CompressionArtifactThresholds();
        return new CompressionArtifactEffect.Parameters(
                resolver.resolveParameterValue(BLOCK_SIZE_FRACTION,
                        sampler -> sampler.sampleDouble(thresholds.blockSizeFraction())),
                resolver.resolveParameterValue(SEVERITY,
                        sampler -> sampler.sampleDouble(thresholds.severity())),
                resolver.resolveParameterValue(COMPRESSION_MODE,
                        sampler -> sampler.sampleCategory(thresholds.preferredMode(),
                                CompressionArtifactEffect.Mode.values())));
    }

    /**
     * Determines the active state of an axis whose selection mode is not random.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param resolver resolver containing the manual value if applicable
     * @param key spacing key for this axis
     * @param mode preferred or manual selection mode
     * @return true for a preferred or nonzero manual spacing
     */
    private static boolean isFixedAxisActive(ParameterResolver resolver, Key<Double> key, Mode mode) {
        return mode == Mode.PREFERRED || resolver.getManualValue(key) != 0;
    }

    /**
     * Selects a random axis conditional on the other axis'sampler fixed state.
     * When the other axis is active, both remaining masks are equally likely.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param resolver resolver containing the fixed choice and shared random stream
     * @param other spacing key for the fixed axis
     * @param otherMode preferred or manual selection mode of the other axis
     * @return true if the random axis must be active or its equal draw selects active
     */
    private static boolean sampleAxisActivation(ParameterResolver resolver, Key<Double> other, Mode otherMode) {
        return !isFixedAxisActive(resolver, other, otherMode)
                || resolver.getRandomSampler().sampleEqualProbabilityBoolean(true);
    }

    /** Manual prepared morph definition; included in discovery, excluded from automatic selection. */
    public static final EffectDefinition<VoronoiMorphEffect.Parameters> VORONOI_MORPH =
            EffectDefinition.createPreparationDependentDefinition("VoronoiMorph", VoronoiMorphEffect.Parameters.class,
                    VoronoiMorphEffect::prepareMorphEffect,
                    VoronoiMorphEffect::createPreparationRequest,
                    (first, next) -> first.configuration().equals(next.configuration()),
                    EffectCatalog::resolveVoronoiMorphParameters, List.of(MORPH_CONFIGURATION, MORPH_PROGRESS));

    /**
     * Constructs a morph configuration from explicit choices. No artistic randomization
     * or default target content is approved; both choices must be supplied manually.
     * @param resolver caller-selected parameter choices
     * @return validated composed morph parameters
     * @throws IllegalArgumentException if either required choice is not manual
     */
    private static VoronoiMorphEffect.Parameters resolveVoronoiMorphParameters(ParameterResolver resolver) {
        return new VoronoiMorphEffect.Parameters(
                resolver.resolveParameterValue(MORPH_CONFIGURATION, sampler -> {
                    throw new IllegalArgumentException("Morph configuration must be specified manually");
                }),
                resolver.resolveParameterValue(MORPH_PROGRESS, sampler -> {
                    throw new IllegalArgumentException("Morph progress must be specified manually");
                }));
    }

    /**
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @return immutable catalog of all sixteen definitions, including manually configured Voronoi
     */
    public static List<EffectDefinition<?>> getAllEffectDefinitions() {
        // Derive only on demand, after catalog constants exist. Policy construction
        // references those constants and never calls this enumeration.
        return EffectParameterPolicies.getAllParameterPolicies().stream()
                .<EffectDefinition<?>>map(EffectParameterPolicy::getDefinition).toList();
    }

    /**
     * Retrieves the derived pool of eligible automatic selections, in stable catalog order.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @return immutable fourteen-effect automatic selection pool, excluding Wave Distortion and Voronoi
     */
    public static List<EffectDefinition<?>> getRandomEffectCandidates() {
        return getAllEffectDefinitions().stream()
                .filter(effect -> effect != WAVE_DISTORTION && effect != VORONOI_MORPH).toList();
    }

    /**
     * Chooses one eligible effect uniformly, independently of its parameter sampling.
     * See the developer guide, "Generation and temporal mathematics — EffectCatalog".
     * @param seed effect-selection seed
     * @return selected built-in effect definition
     */
    public static EffectDefinition<?> selectRandomEffect(long seed) {
        var candidates = getRandomEffectCandidates();
        return candidates.get(new Random(seed).nextInt(candidates.size()));
    }
}
