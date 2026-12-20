package org.glitchlab.api.generation;

import java.util.List;
import java.util.OptionalDouble;

import org.glitchlab.effects.*;
import org.glitchlab.api.morph.VoronoiMorphEffect;
import org.glitchlab.thresholds.*;
import static org.glitchlab.internal.ARGB.BITS_PER_CHANNEL;
import static org.glitchlab.internal.InterpolationMath.interpolateLinearlyWithinEndpoints;
import static org.glitchlab.internal.InterpolationMath.interpolateAngleDegrees;
import static org.glitchlab.internal.InterpolationMath.interpolateLinearlyWithoutOverflow;

/**
 * Defines immutable temporal policies for all built-in effects in {@link EffectCatalog},
 * including manually configured Voronoi morphing.
 * The catalog supplies renderers and parameter sampling; the policies here determine how
 * sampled or explicitly configured parameters evolve and respond to activation.
 * Each policy supplies five functions: artistic validity, automatic target construction,
 * explicit endpoint interpolation, native activation and temporal frequency extraction.
 * The last two may be absent;
 * absent native activation indicates binary activation. Manual-only definitions do not
 * draw automatic targets.
 * Frequency measures motion in cycles or random-control intervals per second for integration.
 * Explicit trajectories use technical parameter limits, not artistic sampling ranges.
 */
public final class EffectParameterPolicies {
    /** Eased transition fraction at which discrete settings switch to the later endpoint. */
    private static final double STRUCTURE_SWITCH = 0.5;

    /**
     * Prevents instantiation of this static catalog of immutable temporal policies.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     */
    private EffectParameterPolicies() { }

    /**
     * Interpolates integer-valued counts using the shared bounded linear formula, then rounds once.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @param a starting count
     * @param b ending count
     * @param u eased interpolation fraction in [0, 1]
     * @return interpolated integer count, rounded to the nearest integer (ties upward)
     */
    private static int interpolateRoundedCount(int a, int b, double u) { return (int) Math.round(interpolateLinearlyWithinEndpoints(a, b, u)); }
    /**
     * Scales a discrete count for native activation; fractional counts cannot be rendered.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @param a unactivated count
     * @param u normalized activation in [0, 1]
     * @return integer count scaled by normalized activation, rounded to the nearest integer
     */
    private static int scaleRoundedCount(int a, double u) { return (int) Math.round(a * u); }
    /**
     * Selects a discrete setting without inventing intermediate categorical values.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @param <P> type of the structural setting
     * @param a earlier setting
     * @param b later setting
     * @param u eased interpolation fraction in [0, 1]
     * @return the earlier structure before halfway, the later structure at and after halfway
     */
    private static <P> P selectStructuralEndpoint(P a, P b, double u) { return u < STRUCTURE_SWITCH ? a : b; }

    /** Shared temporal policy for Noise. */
    public static final EffectParameterPolicy<NoiseEffect.Parameters> NOISE = createNoisePolicy();

    /**
     * Creates the Noise policy, using its threshold record to check automatic targets.
     * Automatic trajectories vary blend strength while retaining block row count, block
     * activation probability, maximum brightness change and color-block choice.
     * Explicit animation interpolates counts by rounding, continuous settings linearly and the
     * color-block flag at the midpoint.
     * Native activation scales blend strength.
     * No temporal frequency is configured.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @return immutable typed policy for Noise
     */
    private static EffectParameterPolicy<NoiseEffect.Parameters> createNoisePolicy() {
        var thresholds = new NoiseThresholds();
        return new EffectParameterPolicy<>(EffectCatalog.NOISE,
                p -> thresholds.blockRowCount().contains(p.blockRowCount())
                        && thresholds.blockActivationProbability().contains(p.blockActivationProbability())
                        && thresholds.maxBrightnessChange().contains(p.maxBrightnessChange())
                        && thresholds.blendStrength().contains(p.blendStrength()),
                (a, b) -> new NoiseEffect.Parameters(a.blockRowCount(),
                        a.blockActivationProbability(),
                        a.maxBrightnessChange(),
                        a.allowColorBlocks(),
                        b.blendStrength()),
                (a, b, u) -> new NoiseEffect.Parameters(
                        interpolateRoundedCount(a.blockRowCount(), b.blockRowCount(), u),
                        interpolateLinearlyWithinEndpoints(a.blockActivationProbability(), b.blockActivationProbability(), u),
                        interpolateLinearlyWithinEndpoints(a.maxBrightnessChange(), b.maxBrightnessChange(), u),
                        selectStructuralEndpoint(a.allowColorBlocks(), b.allowColorBlocks(), u),
                        interpolateLinearlyWithinEndpoints(a.blendStrength(), b.blendStrength(), u)),
                (p, u) -> new NoiseEffect.Parameters(p.blockRowCount(),
                        p.blockActivationProbability(),
                        p.maxBrightnessChange(),
                        p.allowColorBlocks(),
                        p.blendStrength() * u), null);
    }

    /** Shared temporal policy for Horizontal Tear. */
    public static final EffectParameterPolicy<HorizontalTearEffect.Parameters> HORIZONTAL_TEAR = createHorizontalTearPolicy();

    /**
     * Creates the Horizontal Tear policy, using its threshold record to check automatic targets.
     * Automatic trajectories vary maximum horizontal shift fraction while retaining band count,
     * tear-start probability, maximum tear height and displacement profile.
     * Explicit animation rounds band count, interpolates probabilities and fractions linearly
     * and switches the displacement profile at the midpoint.
     * Native activation scales maximum shift fraction.
     * No temporal frequency is configured.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @return immutable typed policy for Horizontal Tear
     */
    private static EffectParameterPolicy<HorizontalTearEffect.Parameters> createHorizontalTearPolicy() {
        var thresholds = new HorizontalTearThresholds();
        return new EffectParameterPolicy<>(EffectCatalog.HORIZONTAL_TEAR,
                p -> thresholds.nominalBandCount().contains(p.nominalBandCount())
                        && thresholds.tearStartProbability().contains(p.tearStartProbability())
                        && thresholds.maxShiftFraction().contains(p.maxShiftFraction())
                        && thresholds.maxTearHeightFraction().contains(p.maxTearHeightFraction()),
                (a, b) -> new HorizontalTearEffect.Parameters(a.nominalBandCount(),
                        a.tearStartProbability(),
                        b.maxShiftFraction(),
                        a.maxTearHeightFraction(), a.displacementProfile()),
                (a, b, u) -> new HorizontalTearEffect.Parameters(
                        interpolateRoundedCount(a.nominalBandCount(), b.nominalBandCount(), u),
                        interpolateLinearlyWithinEndpoints(a.tearStartProbability(), b.tearStartProbability(), u),
                        interpolateLinearlyWithinEndpoints(a.maxShiftFraction(), b.maxShiftFraction(), u),
                        interpolateLinearlyWithinEndpoints(a.maxTearHeightFraction(), b.maxTearHeightFraction(), u),
                        selectStructuralEndpoint(a.displacementProfile(), b.displacementProfile(), u)),
                (p, u) -> new HorizontalTearEffect.Parameters(p.nominalBandCount(),
                        p.tearStartProbability(),
                        p.maxShiftFraction() * u,
                        p.maxTearHeightFraction(), p.displacementProfile()), null);
    }

    /** Shared temporal policy for RGB Split. */
    public static final EffectParameterPolicy<RGBSplitEffect.Parameters> RGB_SPLIT = createRGBSplitPolicy();

    /**
     * Creates the RGB Split policy, using its threshold record to check automatic targets.
     * Automatic trajectories vary shift fraction while retaining direction.
     * Explicit animation interpolates shift fraction linearly and direction along the shortest
     * angular path.
     * Native activation scales shift fraction without changing direction.
     * No temporal frequency is configured.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @return immutable typed policy for RGB Split
     */
    private static EffectParameterPolicy<RGBSplitEffect.Parameters> createRGBSplitPolicy() {
        var thresholds = new RGBSplitThresholds();
        return new EffectParameterPolicy<>(EffectCatalog.RGB_SPLIT,
                p -> thresholds.shiftFraction().contains(p.shiftFraction())
                        && thresholds.directionDegrees().contains(p.directionDegrees()),
                (a, b) -> new RGBSplitEffect.Parameters(b.shiftFraction(),
                        a.directionDegrees()),
                (a, b, u) -> new RGBSplitEffect.Parameters(
                        interpolateLinearlyWithinEndpoints(a.shiftFraction(), b.shiftFraction(), u),
                        interpolateAngleDegrees(a.directionDegrees(), b.directionDegrees(), u)),
                (p, u) -> new RGBSplitEffect.Parameters(p.shiftFraction() * u,
                        p.directionDegrees()), null);
    }

    /** Shared temporal policy for Dead Pixel. */
    public static final EffectParameterPolicy<DeadPixelEffect.Parameters> DEAD_PIXEL = createDeadPixelPolicy();

    /**
     * Creates the Dead Pixel policy, using its threshold record to check automatic targets.
     * Automatic trajectories vary individual-pixel damage probability while retaining damaged
     * row and column counts and color mode.
     * Explicit animation interpolates probability linearly, rounds counts and switches color
     * mode at the midpoint.
     * Native activation scales probability and both line counts, rounding the scaled counts.
     * No temporal frequency is configured.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @return immutable typed policy for Dead Pixel
     */
    private static EffectParameterPolicy<DeadPixelEffect.Parameters> createDeadPixelPolicy() {
        var thresholds = new DeadPixelThresholds();
        return new EffectParameterPolicy<>(EffectCatalog.DEAD_PIXEL,
                p -> thresholds.pixelDamageProbability().contains(p.pixelDamageProbability())
                        && thresholds.damagedRows().contains(p.damagedRows())
                        && thresholds.damagedColumns().contains(p.damagedColumns()),
                (a, b) -> new DeadPixelEffect.Parameters(b.pixelDamageProbability(),
                        a.damagedRows(),
                        a.damagedColumns(),
                        a.colorMode()),
                (a, b, u) -> new DeadPixelEffect.Parameters(
                        interpolateLinearlyWithinEndpoints(a.pixelDamageProbability(), b.pixelDamageProbability(), u),
                        interpolateRoundedCount(a.damagedRows(), b.damagedRows(), u),
                        interpolateRoundedCount(a.damagedColumns(), b.damagedColumns(), u),
                        selectStructuralEndpoint(a.colorMode(), b.colorMode(), u)),
                (p, u) -> new DeadPixelEffect.Parameters(p.pixelDamageProbability() * u,
                        scaleRoundedCount(p.damagedRows(), u),
                        scaleRoundedCount(p.damagedColumns(), u),
                        p.colorMode()), null);
    }

    /** Shared temporal policy for Block Corruption. */
    public static final EffectParameterPolicy<BlockCorruptionEffect.Parameters> BLOCK_CORRUPTION = createBlockCorruptionPolicy();

    /**
     * Creates the Block Corruption policy, using its threshold record to check automatic targets.
     * Automatic trajectories vary block activation probability while retaining block size,
     * maximum shift and corruption mode.
     * Explicit animation interpolates fractions and probability linearly and switches mode at
     * the midpoint.
     * Native activation scales block activation probability.
     * No temporal frequency is configured.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @return immutable typed policy for Block Corruption
     */
    private static EffectParameterPolicy<BlockCorruptionEffect.Parameters> createBlockCorruptionPolicy() {
        var thresholds = new BlockCorruptionThresholds();
        return new EffectParameterPolicy<>(EffectCatalog.BLOCK_CORRUPTION,
                p -> thresholds.blockSizeFraction().contains(p.blockSizeFraction())
                        && thresholds.blockActivationProbability().contains(p.blockActivationProbability())
                        && thresholds.maxShiftFraction().contains(p.maxShiftFraction()),
                (a, b) -> new BlockCorruptionEffect.Parameters(a.blockSizeFraction(),
                        b.blockActivationProbability(),
                        a.maxShiftFraction(),
                        a.mode()),
                (a, b, u) -> new BlockCorruptionEffect.Parameters(
                        interpolateLinearlyWithinEndpoints(a.blockSizeFraction(), b.blockSizeFraction(), u),
                        interpolateLinearlyWithinEndpoints(a.blockActivationProbability(), b.blockActivationProbability(), u),
                        interpolateLinearlyWithinEndpoints(a.maxShiftFraction(), b.maxShiftFraction(), u),
                        selectStructuralEndpoint(a.mode(), b.mode(), u)),
                (p, u) -> new BlockCorruptionEffect.Parameters(p.blockSizeFraction(),
                        p.blockActivationProbability() * u,
                        p.maxShiftFraction(),
                        p.mode()), null);
    }

    /** Shared temporal policy for VHS Roll. */
    public static final EffectParameterPolicy<VHSRollEffect.Parameters> VHS_ROLL = createVHSRollPolicy();

    /**
     * Creates the VHS Roll policy, using its threshold record to check automatic targets.
     * Automatic trajectories vary shift fraction while retaining band height, signed roll
     * frequency and edge shape.
     * Explicit animation interpolates fractions linearly, signed frequency with overflow-safe
     * interpolation and edge shape at the midpoint.
     * Native activation scales shift fraction without changing frequency.
     * The frequency extractor reads signed roll cycles per second.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @return immutable typed policy for VHS Roll
     */
    private static EffectParameterPolicy<VHSRollEffect.Parameters> createVHSRollPolicy() {
        var thresholds = new VHSRollThresholds();
        return new EffectParameterPolicy<>(EffectCatalog.VHS_ROLL,
                p -> thresholds.bandHeightFraction().contains(p.bandHeightFraction())
                        && thresholds.shiftFraction().contains(p.shiftFraction())
                        && thresholds.frequencyMagnitudeHz().contains(Math.abs(p.rollCyclesPerSecond())),
                (a, b) -> new VHSRollEffect.Parameters(a.bandHeightFraction(),
                        b.shiftFraction(),
                        a.rollCyclesPerSecond(),
                        a.edgeShape()),
                (a, b, u) -> new VHSRollEffect.Parameters(
                        interpolateLinearlyWithinEndpoints(a.bandHeightFraction(), b.bandHeightFraction(), u),
                        interpolateLinearlyWithinEndpoints(a.shiftFraction(), b.shiftFraction(), u),
                        interpolateLinearlyWithoutOverflow(a.rollCyclesPerSecond(), b.rollCyclesPerSecond(), u),
                        selectStructuralEndpoint(a.edgeShape(), b.edgeShape(), u)),
                (p, u) -> new VHSRollEffect.Parameters(p.bandHeightFraction(),
                        p.shiftFraction() * u,
                        p.rollCyclesPerSecond(),
                        p.edgeShape()), VHSRollEffect.Parameters::rollCyclesPerSecond);
    }

    /** Shared temporal policy for Jitter. */
    public static final EffectParameterPolicy<JitterEffect.Parameters> JITTER = createJitterPolicy();

    /**
     * Creates the Jitter policy, using its threshold record to check automatic targets.
     * Automatic trajectories vary maximum shift fraction while retaining frequency and motion mode.
     * Explicit animation interpolates maximum shift and nonnegative frequency and switches
     * motion mode at the midpoint.
     * Native activation scales maximum shift fraction without changing frequency.
     * The frequency extractor reads nonnegative random-control intervals per second.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @return immutable typed policy for Jitter
     */
    private static EffectParameterPolicy<JitterEffect.Parameters> createJitterPolicy() {
        var thresholds = new JitterThresholds();
        return new EffectParameterPolicy<>(EffectCatalog.JITTER,
                p -> thresholds.maxShiftFraction().contains(p.maxShiftFraction())
                        && thresholds.frequencyHz().contains(p.frequencyHz()),
                (a, b) -> new JitterEffect.Parameters(b.maxShiftFraction(),
                        a.frequencyHz(),
                        a.mode()),
                (a, b, u) -> new JitterEffect.Parameters(
                        interpolateLinearlyWithinEndpoints(a.maxShiftFraction(), b.maxShiftFraction(), u),
                        interpolateLinearlyWithoutOverflow(a.frequencyHz(), b.frequencyHz(), u),
                        selectStructuralEndpoint(a.mode(), b.mode(), u)),
                (p, u) -> new JitterEffect.Parameters(p.maxShiftFraction() * u,
                        p.frequencyHz(),
                        p.mode()), JitterEffect.Parameters::frequencyHz);
    }

    /** Shared temporal policy for Signal Dropout. */
    public static final EffectParameterPolicy<SignalDropoutEffect.Parameters> SIGNAL_DROPOUT = createSignalDropoutPolicy();

    /**
     * Creates the Signal Dropout policy, using its threshold record to check automatic targets.
     * Automatic trajectories vary strength while retaining band height, activation probability
     * and dropout mode.
     * Explicit animation interpolates fractions and strength linearly and switches mode at the midpoint.
     * Native activation scales strength.
     * No temporal frequency is configured.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @return immutable typed policy for Signal Dropout
     */
    private static EffectParameterPolicy<SignalDropoutEffect.Parameters> createSignalDropoutPolicy() {
        var thresholds = new SignalDropoutThresholds();
        return new EffectParameterPolicy<>(EffectCatalog.SIGNAL_DROPOUT,
                p -> thresholds.bandHeightFraction().contains(p.bandHeightFraction())
                        && thresholds.bandActivationProbability().contains(p.bandActivationProbability())
                        && thresholds.strength().contains(p.strength()),
                (a, b) -> new SignalDropoutEffect.Parameters(a.bandHeightFraction(),
                        a.bandActivationProbability(),
                        b.strength(),
                        a.mode()),
                (a, b, u) -> new SignalDropoutEffect.Parameters(
                        interpolateLinearlyWithinEndpoints(a.bandHeightFraction(), b.bandHeightFraction(), u),
                        interpolateLinearlyWithinEndpoints(a.bandActivationProbability(), b.bandActivationProbability(), u),
                        interpolateLinearlyWithinEndpoints(a.strength(), b.strength(), u),
                        selectStructuralEndpoint(a.mode(), b.mode(), u)),
                (p, u) -> new SignalDropoutEffect.Parameters(p.bandHeightFraction(),
                        p.bandActivationProbability(),
                        p.strength() * u,
                        p.mode()), null);
    }

    /** Shared temporal policy for Chromatic Smear. */
    public static final EffectParameterPolicy<ChromaticSmearEffect.Parameters> CHROMATIC_SMEAR = createChromaticSmearPolicy();

    /**
     * Creates the Chromatic Smear policy, using its threshold record to check automatic targets.
     * Automatic trajectories vary strength while retaining smear length and direction.
     * Explicit animation interpolates length and strength linearly and switches direction at
     * the midpoint.
     * Native activation scales strength.
     * No temporal frequency is configured.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @return immutable typed policy for Chromatic Smear
     */
    private static EffectParameterPolicy<ChromaticSmearEffect.Parameters> createChromaticSmearPolicy() {
        var thresholds = new ChromaticSmearThresholds();
        return new EffectParameterPolicy<>(EffectCatalog.CHROMATIC_SMEAR,
                p -> thresholds.lengthFraction().contains(p.lengthFraction())
                        && thresholds.strength().contains(p.strength()),
                (a, b) -> new ChromaticSmearEffect.Parameters(a.lengthFraction(),
                        b.strength(),
                        a.direction()),
                (a, b, u) -> new ChromaticSmearEffect.Parameters(
                        interpolateLinearlyWithinEndpoints(a.lengthFraction(), b.lengthFraction(), u),
                        interpolateLinearlyWithinEndpoints(a.strength(), b.strength(), u),
                        selectStructuralEndpoint(a.direction(), b.direction(), u)),
                (p, u) -> new ChromaticSmearEffect.Parameters(p.lengthFraction(),
                        p.strength() * u,
                        p.direction()), null);
    }

    /** Shared temporal policy for Wave Distortion. */
    public static final EffectParameterPolicy<WaveDistortionEffect.Parameters> WAVE_DISTORTION = createWaveDistortionPolicy();

    /**
     * Creates the Wave Distortion policy, using its threshold record to check automatic targets.
     * Automatic trajectories vary amplitude fraction while retaining spatial cycles, signed
     * temporal frequency, axis and edge behavior.
     * Explicit animation interpolates amplitude and spatial cycles linearly, signed frequency
     * without overflow and categorical settings at the midpoint.
     * Native activation scales amplitude without changing frequency.
     * The frequency extractor reads signed temporal cycles per second.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @return immutable typed policy for Wave Distortion
     */
    private static EffectParameterPolicy<WaveDistortionEffect.Parameters> createWaveDistortionPolicy() {
        var thresholds = new WaveDistortionThresholds();
        return new EffectParameterPolicy<>(EffectCatalog.WAVE_DISTORTION,
                p -> thresholds.amplitudeFraction().contains(p.amplitudeFraction())
                        && thresholds.spatialCycles().contains(p.spatialCycles())
                        && thresholds.frequencyMagnitudeHz().contains(Math.abs(p.temporalFrequencyHz())),
                (a, b) -> new WaveDistortionEffect.Parameters(b.amplitudeFraction(),
                        a.spatialCycles(),
                        a.temporalFrequencyHz(),
                        a.axis(),
                        a.edgeBehavior()),
                (a, b, u) -> new WaveDistortionEffect.Parameters(
                        interpolateLinearlyWithinEndpoints(a.amplitudeFraction(), b.amplitudeFraction(), u),
                        interpolateLinearlyWithinEndpoints(a.spatialCycles(), b.spatialCycles(), u),
                        interpolateLinearlyWithoutOverflow(a.temporalFrequencyHz(), b.temporalFrequencyHz(), u),
                        selectStructuralEndpoint(a.axis(), b.axis(), u),
                        selectStructuralEndpoint(a.edgeBehavior(), b.edgeBehavior(), u)),
                (p, u) -> new WaveDistortionEffect.Parameters(p.amplitudeFraction() * u,
                        p.spatialCycles(),
                        p.temporalFrequencyHz(),
                        p.axis(),
                        p.edgeBehavior()), WaveDistortionEffect.Parameters::temporalFrequencyHz);
    }

    /** Shared temporal policy for Compression Artifact. */
    public static final EffectParameterPolicy<CompressionArtifactEffect.Parameters> COMPRESSION_ARTIFACT = createCompressionArtifactPolicy();

    /**
     * Creates the Compression Artifact policy, using its threshold record to check automatic targets.
     * Automatic trajectories vary severity while retaining block size and mode.
     * Explicit animation interpolates block size and severity linearly and switches mode at the
     * midpoint.
     * Native activation scales severity.
     * No temporal frequency is configured.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @return immutable typed policy for Compression Artifact
     */
    private static EffectParameterPolicy<CompressionArtifactEffect.Parameters> createCompressionArtifactPolicy() {
        var thresholds = new CompressionArtifactThresholds();
        return new EffectParameterPolicy<>(EffectCatalog.COMPRESSION_ARTIFACT,
                p -> thresholds.blockSizeFraction().contains(p.blockSizeFraction())
                        && thresholds.severity().contains(p.severity()),
                (a, b) -> new CompressionArtifactEffect.Parameters(a.blockSizeFraction(),
                        b.severity(),
                        a.mode()),
                (a, b, u) -> new CompressionArtifactEffect.Parameters(
                        interpolateLinearlyWithinEndpoints(a.blockSizeFraction(), b.blockSizeFraction(), u),
                        interpolateLinearlyWithinEndpoints(a.severity(), b.severity(), u),
                        selectStructuralEndpoint(a.mode(), b.mode(), u)),
                (p, u) -> new CompressionArtifactEffect.Parameters(p.blockSizeFraction(),
                        p.severity() * u,
                        p.mode()), null);
    }

    /** Shared temporal policy for Scanline. */
    public static final EffectParameterPolicy<ScanLineEffect.Parameters> SCANLINES = createScanlinePolicy();

    /**
     * Creates the Scanline policy, using its threshold record to check automatic targets.
     * Automatic trajectories vary darkness while retaining nominal scanline count, thickness,
     * randomization and transition flags.
     * Explicit animation rounds scanline count, interpolates thickness and darkness linearly
     * and switches flags at the midpoint.
     * Native activation scales darkness.
     * No temporal frequency is configured.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @return immutable typed policy for Scanline
     */
    private static EffectParameterPolicy<ScanLineEffect.Parameters> createScanlinePolicy() {
        var thresholds = new ScanLineThresholds();
        return new EffectParameterPolicy<>(EffectCatalog.SCANLINES,
                p -> thresholds.nominalScanlineCount().contains(p.nominalScanlineCount()) && thresholds.thickness(p.nominalScanlineCount()).contains(p.thicknessFraction())
                && thresholds.darkness().contains(p.darkness()),
                (a, b) -> new ScanLineEffect.Parameters(a.nominalScanlineCount(), a.thicknessFraction(), b.darkness(),
                        a.randomizeDarkness(), a.transitionLines()),
                (a, b, u) -> new ScanLineEffect.Parameters(
                        interpolateRoundedCount(a.nominalScanlineCount(), b.nominalScanlineCount(), u),
                        interpolateLinearlyWithinEndpoints(a.thicknessFraction(), b.thicknessFraction(), u),
                        interpolateLinearlyWithinEndpoints(a.darkness(), b.darkness(), u),
                        selectStructuralEndpoint(a.randomizeDarkness(), b.randomizeDarkness(), u),
                        selectStructuralEndpoint(a.transitionLines(), b.transitionLines(), u)),
                (p, u) -> new ScanLineEffect.Parameters(p.nominalScanlineCount(), p.thicknessFraction(), p.darkness() * u,
                        p.randomizeDarkness(), p.transitionLines()), null);
    }

    /** Shared temporal policy for Pixel Sort. */
    public static final EffectParameterPolicy<PixelSortEffect.Parameters> PIXEL_SORT = createPixelSortPolicy();

    /**
     * Creates the Pixel Sort policy, using its threshold record to check automatic targets.
     * Automatic trajectories vary run activation probability (fixed by its artistic range)
     * while retaining axis, metric, order, luma window, block size and maximum run fraction.
     * Explicit animation interpolates the luma window, run fraction and probability linearly,
     * guards ordered luma limits and switches categorical settings at the midpoint.
     * Native activation scales run activation probability.
     * No temporal frequency is configured.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @return immutable typed policy for Pixel Sort
     */
    private static EffectParameterPolicy<PixelSortEffect.Parameters> createPixelSortPolicy() {
        var thresholds = new PixelSortThresholds();
        var lower = new DoubleRange(thresholds.unrestrictedWindow().lower(),
                OptionalDouble.of(thresholds.preferredWindow().lower()), thresholds.narrowWindow().lower());
        return new EffectParameterPolicy<>(EffectCatalog.PIXEL_SORT,
                p -> lower.contains(p.minimumLuma())
                && p.maximumLuma() >= thresholds.narrowWindow().upper()
                && p.maximumLuma() <= thresholds.unrestrictedWindow().upper()
                && thresholds.maxRunFraction().contains(p.maxRunFraction())
                && thresholds.runActivationProbability().contains(p.runActivationProbability())
                && thresholds.blockSizePixels().contains(p.blockSizePixels()),
                (a, b) -> new PixelSortEffect.Parameters(a.axis(), a.metric(), a.order(), a.minimumLuma(),
                        a.maximumLuma(), a.maxRunFraction(), b.runActivationProbability(), a.blockSizePixels()),
                (a, b, u) -> {
                    double minimum = interpolateLinearlyWithinEndpoints(a.minimumLuma(), b.minimumLuma(), u);
                    // Preserve the ordered window even if rounding perturbs nearly equal limits.
                    return new PixelSortEffect.Parameters(
                            selectStructuralEndpoint(a.axis(), b.axis(), u),
                            selectStructuralEndpoint(a.metric(), b.metric(), u),
                            selectStructuralEndpoint(a.order(), b.order(), u),
                            minimum,
                            Math.max(minimum, interpolateLinearlyWithinEndpoints(a.maximumLuma(), b.maximumLuma(), u)),
                            interpolateLinearlyWithinEndpoints(a.maxRunFraction(), b.maxRunFraction(), u),
                            interpolateLinearlyWithinEndpoints(a.runActivationProbability(), b.runActivationProbability(), u),
                            selectStructuralEndpoint(a.blockSizePixels(), b.blockSizePixels(), u));
                },
                (p, u) -> new PixelSortEffect.Parameters(p.axis(), p.metric(), p.order(), p.minimumLuma(),
                        p.maximumLuma(), p.maxRunFraction(), p.runActivationProbability() * u, p.blockSizePixels()), null);
    }

    /** Shared temporal policy for Bit Depth Reduction. */
    public static final EffectParameterPolicy<BitDepthReductionEffect.Parameters> BIT_DEPTH_REDUCTION = createBitDepthReductionPolicy();

    /**
     * Creates the Bit Depth Reduction policy, using its threshold record to check automatic targets.
     * Automatic trajectories retain all settings, including bit count, mode and dither.
     * Explicit animation rounds interpolated bit counts and switches mode and dither at the midpoint.
     * Native activation scales the number of removed bits, rounding before subtracting from the
     * full channel depth.
     * No temporal-frequency extractor is supplied.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @return immutable typed policy for Bit Depth Reduction
     */
    private static EffectParameterPolicy<BitDepthReductionEffect.Parameters> createBitDepthReductionPolicy() {
        var thresholds = new BitDepthReductionThresholds();
        return new EffectParameterPolicy<>(EffectCatalog.BIT_DEPTH_REDUCTION,
                p -> thresholds.bitsPerComponent(p.mode()).contains(p.bitsPerComponent()),
                (a, b) -> a, // bit count and mode are discrete; ordinary trajectories keep both fixed
                (a, b, u) -> new BitDepthReductionEffect.Parameters(
                        interpolateRoundedCount(a.bitsPerComponent(), b.bitsPerComponent(), u),
                        selectStructuralEndpoint(a.mode(), b.mode(), u),
                        selectStructuralEndpoint(a.dither(), b.dither(), u)),
                (p, u) -> new BitDepthReductionEffect.Parameters(BITS_PER_CHANNEL - scaleRoundedCount(BITS_PER_CHANNEL - p.bitsPerComponent(), u),
                        p.mode(), p.dither()), null);
    }

    /** Shared temporal policy for Chroma Subsampling. */
    public static final EffectParameterPolicy<ChromaSubsamplingEffect.Parameters> CHROMA_SUBSAMPLING = createChromaSubsamplingPolicy();

    /**
     * Creates the Chroma Subsampling policy, using its threshold record to check automatic targets.
     * Automatic trajectories vary strength while retaining horizontal and vertical spacing and
     * sampling mode.
     * Explicit animation interpolates spacing and strength linearly and switches mode at the midpoint.
     * Native activation scales strength.
     * No temporal frequency is configured.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @return immutable typed policy for Chroma Subsampling
     */
    private static EffectParameterPolicy<ChromaSubsamplingEffect.Parameters> createChromaSubsamplingPolicy() {
        var thresholds = new ChromaSubsamplingThresholds();
        return new EffectParameterPolicy<>(EffectCatalog.CHROMA_SUBSAMPLING,
                p -> (p.horizontalSpacingFraction() != 0 || p.verticalSpacingFraction() != 0)
                && isValidAxisSpacing(p.horizontalSpacingFraction(), thresholds.activeSpacingFraction())
                && isValidAxisSpacing(p.verticalSpacingFraction(), thresholds.activeSpacingFraction()) && thresholds.strength().contains(p.strength()),
                (a, b) -> new ChromaSubsamplingEffect.Parameters(a.horizontalSpacingFraction(), a.verticalSpacingFraction(),
                        b.strength(), a.mode()),
                (a, b, u) -> new ChromaSubsamplingEffect.Parameters(
                        interpolateLinearlyWithinEndpoints(a.horizontalSpacingFraction(), b.horizontalSpacingFraction(), u),
                        interpolateLinearlyWithinEndpoints(a.verticalSpacingFraction(), b.verticalSpacingFraction(), u),
                        interpolateLinearlyWithinEndpoints(a.strength(), b.strength(), u),
                        selectStructuralEndpoint(a.mode(), b.mode(), u)),
                (p, u) -> new ChromaSubsamplingEffect.Parameters(p.horizontalSpacingFraction(), p.verticalSpacingFraction(),
                        p.strength() * u, p.mode()), null);
    }

    /**
     * Checks whether an axis is disabled or uses a permitted active spacing.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @param spacing normalized spacing fraction; zero disables the axis
     * @param range inclusive artistic range for active spacing
     * @return whether spacing disables the axis or belongs to its active artistic range
     */
    private static boolean isValidAxisSpacing(double spacing, DoubleRange range) { return spacing == 0 || range.contains(spacing); }

    /**
     * Manual morph policy. There are no automatic artistic targets: the false predicate
     * rejects automatic-range checks, not technically valid explicit parameter records.
     * The fixed-structure merger is never reached because automatic resolution rejects
     * missing manual choices before drawing a target. Explicit transitions interpolate
     * only progress; the trajectory has already validated identical preparation settings.
     * Null activation means binary activation (zero bypasses execution, one preserves
     * parameters). Morph progress is a position, not intensity.
     * Null temporal frequency means
     * that progress is evaluated directly from keyframes, not integrated as cycles.
     */
    public static final EffectParameterPolicy<VoronoiMorphEffect.Parameters> VORONOI_MORPH =
            new EffectParameterPolicy<>(EffectCatalog.VORONOI_MORPH,
                    ignored -> false, (ignoredFirst, next) -> next,
                    (first, next, fraction) -> new VoronoiMorphEffect.Parameters(first.configuration(),
                            interpolateLinearlyWithinEndpoints(first.progress(), next.progress(), fraction)),
                    null, null);

    /**
     * Returns all built-in policies in stable catalog order, not a recommended processing order.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicies".
     * @return immutable list of all sixteen effect policies, including manually configured Voronoi
     */
    public static List<EffectParameterPolicy<?>> getAllParameterPolicies() {
        return List.of(SCANLINES, NOISE, HORIZONTAL_TEAR, RGB_SPLIT, DEAD_PIXEL, BLOCK_CORRUPTION,
                VHS_ROLL, JITTER, SIGNAL_DROPOUT, CHROMATIC_SMEAR, PIXEL_SORT, BIT_DEPTH_REDUCTION,
                CHROMA_SUBSAMPLING, WAVE_DISTORTION, COMPRESSION_ARTIFACT, VORONOI_MORPH);
    }

    /**
     * Finds the authoritative built-in policy by its exact catalog identifier.
     * Both recipe decoding and effect selection use the same existing policy list;
     * no second name-to-policy registry is maintained.
     * @param effectName exact stable identifier from the effect definition
     * @return matching built-in parameter policy
     * @throws IllegalArgumentException if the identifier is unknown
     */
    public static EffectParameterPolicy<?> findParameterPolicy(String effectName) {
        return getAllParameterPolicies().stream()
                .filter(policy -> policy.getName().equals(effectName))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unknown effect: " + effectName));
    }

}
