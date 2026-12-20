package org.glitchlab.api.generation;

import org.glitchlab.api.stack.EffectStepFactory;

import java.awt.image.BufferedImage;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import org.glitchlab.api.*;
import org.glitchlab.api.morph.VoronoiMorphParameters;
import org.glitchlab.effects.*;
import org.glitchlab.thresholds.*;

/** Executable dependency-free checks of sampling, transitions, native activation and replay. */
public final class GenerationCheck {
    /** Prevents construction of this static verification utility.
     */
    private GenerationCheck() { }
    /** Number of generated configurations checked. */
    private static long configurations;
    /** Number of interpolation transitions checked. */
    private static long transitions;
    /** Number of deterministic replays checked. */
    private static long replays;

    /** Runs the generation verification as a standalone command.
     * @param args unused command-line arguments
     * @throws Exception if verification setup or execution fails
     */
    public static void main(String[] args) throws Exception { run(); }

    /** Runs seeded generation, interpolation, activation, distribution and replay checks for the registered policies.
     * @throws Exception if verification setup or execution fails
     */
    public static void run() throws Exception {
        configurations = transitions = replays = 0;
        var source = new BufferedImage(73, 57, BufferedImage.TYPE_INT_ARGB);
        var random = new Random(98);
        for (int y = 0; y < source.getHeight(); y++) {
            for (int x = 0; x < source.getWidth(); x++) source.setRGB(x, y, random.nextInt());
        }
        int[] original = pixels(source);
        check(EffectParameterPolicies.getAllParameterPolicies().size() == 16
                && new HashSet<>(EffectParameterPolicies.getAllParameterPolicies()).size() == 16, "complete catalog");
        for (var profile : EffectParameterPolicies.getAllParameterPolicies().stream()
                .filter(candidate -> !candidate.getDefinition().requiresPreparation()).toList()) verifyProfile(profile, source);
        dependentTransitions();
        fixedPixelSortCoverage();
        approvedBitDepth();
        distributions();
        fixedStructures();
        invalidInputs();
        stackReplay(source);
        check(Arrays.equals(original, pixels(source)), "source changed");
        System.out.printf("Generator checks passed: %,d samples, %,d trajectory evaluations, %,d frame replays%n",
                configurations, transitions, replays);
    }

    /** Exercises the supplied typed policy with the representative fixture.
     * @param profile typed parameter policy under test
     * @param source source fixture
     * @param <P> effect parameter type
     * @throws Exception if verification setup or execution fails
     */
    private static <P> void verifyProfile(EffectParameterPolicy<P> profile, BufferedImage source) throws Exception {
        verifySampledTrajectories(profile);
        verifyExplicitTransitions(profile);
        verifyActivationAndReplay(profile, source);
    }

    /** Checks generated keyframe trajectories over representative times and seeds.
     * @param profile typed parameter policy under test
     * @param <P> effect parameter type
     */
    private static <P> void verifySampledTrajectories(EffectParameterPolicy<P> profile) {
        for (var policy : SamplingPolicy.values()) {
            for (int seed = 0; seed < 500; seed++) {
                long key = seed * 1_000_003L;
                P sample = profile.sampleParameters(key, policy);
                check(profile.isWithinArtisticRanges(sample), profile.getName() + " active sample");
                check(sample.equals(profile.sampleParameters(key, policy)), "seed replay");
                if (policy == SamplingPolicy.EXACT_PREFERRED) check(sample.equals(profile.sampleParameters(0, policy)), "exact seed independence");
                configurations++;
            }
            for (var interpolation : InterpolationMode.values()) {
                var curve = profile.createParameterTrajectory(9, policy, List.of(0.0, .3, 1.6, 3.0), interpolation);
                var replay = profile.createParameterTrajectory(9, policy, List.of(0.0, .3, 1.6, 3.0), interpolation);
                check(curve.keyframes().equals(replay.keyframes()), "keyframe replay");
                for (int j = 300; j >= 0; j--) {
                    double time = j / 100.0;
                    P p = curve.evaluateParametersAtTime(time);
                    check(profile.isWithinArtisticRanges(p) && p.equals(replay.evaluateParametersAtTime(time)), "curve replay/bounds");
                    transitions++;
                }
                for (var k : curve.keyframes()) check(curve.evaluateParametersAtTime(k.seconds()).equals(k.value()), "exact endpoint");
                check(curve.evaluateParametersAtTime(-1).equals(curve.keyframes().getFirst().value()), "left clamp");
                check(curve.evaluateParametersAtTime(99).equals(curve.keyframes().getLast().value()), "right clamp");
            }
        }
    }

    /** Checks manually supplied keyframes and each transition mode.
     * @param profile typed parameter policy under test
     * @param <P> effect parameter type
     */
    private static <P> void verifyExplicitTransitions(EffectParameterPolicy<P> profile) {
        // Independent endpoints exercise numeric interpolation and categorical changes.
        for (int seed = 0; seed < 32; seed++) {
            P a = profile.sampleParameters(seed * 100003L, SamplingPolicy.UNIFORM);
            P b = profile.sampleParameters(seed * 77777L + 29, SamplingPolicy.UNIFORM);
            for (var interpolation : InterpolationMode.values()) {
                var curve = profile.createParameterTrajectory(List.of(new Keyframe<>(0, a, interpolation),
                        new Keyframe<>(1, b, interpolation)));
                for (int j = 0; j <= 100; j++) {
                    check(curve.evaluateParametersAtTime(j / 100.0) != null, "technically valid explicit record");
                    transitions++;
                }
            }
        }
    }

    /** Checks activation, rendering and repeated seeded parameter evaluation.
     * @param profile typed parameter policy under test
     * @param source source fixture
     * @param <P> effect parameter type
     * @throws Exception if verification setup or execution fails
     */
    private static <P> void verifyActivationAndReplay(EffectParameterPolicy<P> profile, BufferedImage source) throws Exception {
        var p = profile.sampleParameters(134, SamplingPolicy.EXACT_PREFERRED);
        var context = new EffectContext(74, .7);
        check(profile.calculateActivatedParameters(p, 1).equals(p), "activation one");
        same(source, EffectStepFactory.createEffectStepFromExplicitParameters(profile, p, 0, context, EffectRegion.FULL_IMAGE).apply(source), profile.getName() + " zero identity");
        var curve = profile.createParameterTrajectory(331, List.of(0.0, .75, 2.0));
        var envelope = new ActivationCurve(List.of(new Keyframe<Double>(0, 0.0, InterpolationMode.SMOOTH),
                new Keyframe<Double>(.5, 1.0, InterpolationMode.HOLD),
                new Keyframe<Double>(1, 0.0, InterpolationMode.HOLD),
                new Keyframe<Double>(1.25, 1.0, InterpolationMode.SMOOTH),
                new Keyframe<Double>(2, 0.0, InterpolationMode.HOLD)));
        var expected = new ArrayList<BufferedImage>();
        for (int f = 0; f <= 24; f++) {
            double time = f / 12.0;
            expected.add(new EffectStep<>(profile.getDefinition().getOrdinaryRenderer(), profile.calculateActivatedParameters(curve.evaluateParametersAtTime(time), envelope.evaluateActivationStrengthAtTime(time)), new EffectContext(75, time), EffectRegion.FULL_IMAGE).apply(source));
        }
        try (var pool = Executors.newFixedThreadPool(3)) {
            var jobs = new ArrayList<Future<?>>();
            for (int f = 48; f >= 0; f -= 2) {
                final int frame = f;
                jobs.add(pool.submit(() -> {
                    double time = frame / 24.0;
                    same(expected.get(frame / 2), EffectStepFactory.createEffectStepFromExplicitParameters(profile, curve.evaluateParametersAtTime(time), envelope.evaluateActivationStrengthAtTime(time),
                            new EffectContext(75, time), EffectRegion.FULL_IMAGE).apply(source), "concurrent common time");
                }));
            }
            for (var job : jobs) { job.get(); replays++; }
        }
        same(source, expected.getFirst(), "onset");
        same(source, expected.getLast(), "recovery");
    }

    /** Checks dependent parameter invariants throughout interpolation.
     */
    private static void dependentTransitions() {
        var a = new ScanLineEffect.Parameters(80, .30, 30 / 255.0, false, false);
        var b = new ScanLineEffect.Parameters(170, .75, 150 / 255.0, true, true);
        for (boolean reverse : new boolean[]{false, true}) {
            var curve = EffectParameterPolicies.SCANLINES.createParameterTrajectory(List.of(new Keyframe<>(0, reverse ? b : a, InterpolationMode.SMOOTH),
                    new Keyframe<>(1, reverse ? a : b, InterpolationMode.SMOOTH)));
            for (int i = 0; i <= 10000; i++) {
                var p = curve.evaluateParametersAtTime(i / 10000.0);
                double u = i / 10000.0;
                double eased = u * u * (3 - 2 * u);
                var first = reverse ? b : a;
                var last = reverse ? a : b;
                check(p.nominalScanlineCount() == Math.round(first.nominalScanlineCount()
                        + (last.nominalScanlineCount() - first.nominalScanlineCount()) * eased), "rounded scan count");
                check(Math.abs(p.thicknessFraction() - (first.thicknessFraction()
                        + (last.thicknessFraction() - first.thicknessFraction()) * eased)) < 1e-12, "continuous scan thickness");
                transitions++;
            }
            check(Math.abs(curve.evaluateParametersAtTime(.5).thicknessFraction() - .525) < 1e-12, "scan midpoint thickness");
        }
        var luma = new BitDepthReductionEffect.Parameters(1, BitDepthReductionEffect.Mode.LUMA, true);
        var rgb = new BitDepthReductionEffect.Parameters(2, BitDepthReductionEffect.Mode.RGB, false);
        for (boolean reverse : new boolean[]{false, true}) {
            var curve = EffectParameterPolicies.BIT_DEPTH_REDUCTION.createParameterTrajectory(List.of(new Keyframe<>(0, reverse ? rgb : luma, InterpolationMode.LINEAR),
                    new Keyframe<>(1, reverse ? luma : rgb, InterpolationMode.LINEAR)));
            for (int i = 0; i <= 1000; i++) {
                var p = curve.evaluateParametersAtTime(i / 1000.0);
                check(p.bitsPerComponent() == Math.round(reverse ? 2 - i / 1000.0 : 1 + i / 1000.0), "rounded bit count"); transitions++;
            }
            check(curve.evaluateParametersAtTime(.5).bitsPerComponent() >= 2, "bit midpoint");
        }
        var horizontal = new ChromaSubsamplingEffect.Parameters(.04, 0, .50, ChromaSubsamplingEffect.Mode.SHARP);
        var vertical = new ChromaSubsamplingEffect.Parameters(0, .16, 1, ChromaSubsamplingEffect.Mode.INTERPOLATED);
        var curve = EffectParameterPolicies.CHROMA_SUBSAMPLING.createParameterTrajectory(List.of(new Keyframe<>(0, horizontal, InterpolationMode.LINEAR),
                new Keyframe<>(1, vertical, InterpolationMode.LINEAR)));
        check(Math.abs(curve.evaluateParametersAtTime(.499).horizontalSpacingFraction() - .02004) < 1e-12
                && Math.abs(curve.evaluateParametersAtTime(.499).verticalSpacingFraction() - .07984) < 1e-12, "chroma continuous before midpoint");
        check(curve.evaluateParametersAtTime(.5).horizontalSpacingFraction() == .02 && curve.evaluateParametersAtTime(.5).verticalSpacingFraction() == .08, "chroma continuous midpoint");
    }

    /** Independent checks of the owner-approved final bit-depth range. */
    private static void approvedBitDepth() {
        var profile = EffectParameterPolicies.BIT_DEPTH_REDUCTION;
        for (var policy : SamplingPolicy.values()) {
            for (int seed = 0; seed < 500; seed++) {
                var p = profile.sampleParameters(seed * 1_000_003L, policy);
                int minimum = p.mode() == BitDepthReductionEffect.Mode.RGB ? 2 : 1;
                check(p.bitsPerComponent() >= minimum && p.bitsPerComponent() <= 4, "bit-depth sample bounds");
                if (policy == SamplingPolicy.EXACT_PREFERRED) {
                    check(p.equals(new BitDepthReductionEffect.Parameters(3, BitDepthReductionEffect.Mode.RGB, false)),
                            "bit-depth preferred settings");
                }
            }
        }
        for (var mode : BitDepthReductionEffect.Mode.values()) {
            var oldWeak = new BitDepthReductionEffect.Parameters(5, mode, false);
            check(!profile.isWithinArtisticRanges(oldWeak), "five bits is manual-only");
            int strongest = mode == BitDepthReductionEffect.Mode.RGB ? 2 : 1;
            var active = new BitDepthReductionEffect.Parameters(strongest, mode, false);
            check(profile.isWithinArtisticRanges(active), "strongest configuration");
            check(profile.calculateActivatedParameters(active, 0).bitsPerComponent() == 8, "bit-depth identity");
        }
        System.out.println("Approved bit-depth checks passed: 1500 samples, mode-specific bounds and activation");
    }

    /** Checks that automated PixelSort generation retains the approved full activation probability.
     */
    private static void fixedPixelSortCoverage() {
        var profile = EffectParameterPolicies.PIXEL_SORT;
        for (var policy : SamplingPolicy.values()) {
            for (int seed = 0; seed < 500; seed++) {
                var p = profile.sampleParameters(seed * 1_000_003L, policy);
                check(p.runActivationProbability() == 1, "automated pixel-sort sample coverage");
            }
            for (var interpolation : InterpolationMode.values()) {
                var curve = profile.createParameterTrajectory(4172, policy, List.of(0.0, .3, 1.6, 3.0), interpolation);
                for (int i = 0; i <= 300; i++) {
                    check(curve.evaluateParametersAtTime(i / 100.0).runActivationProbability() == 1, "automated pixel-sort trajectory coverage");
                }
            }
        }
        var active = profile.sampleParameters(4172);
        var manual = new PixelSortEffect.Parameters(active.axis(), active.metric(), active.order(),
                active.minimumLuma(), active.maximumLuma(), active.maxRunFraction(), .65, 1);
        check(manual.runActivationProbability() == .65 && !profile.isWithinArtisticRanges(manual), "manual coverage remains legal, not an automated active target");
        check(profile.createConstantTrajectory(manual).evaluateParametersAtTime(2).equals(manual), "manual typed coverage");
        check(profile.calculateActivatedParameters(active, 0).runActivationProbability() == 0
                && profile.calculateActivatedParameters(active, .5).runActivationProbability() == .5
                && profile.calculateActivatedParameters(active, 1).runActivationProbability() == 1, "separate native activation remains available");
        System.out.println("Pixel sort: 1,500 fixed-coverage samples and 2,709 trajectory evaluations passed; manual coverage and activation retained");
    }

    /** Checks seeded sampling distribution and categorical reachability.
     */
    private static void distributions() {
        var t = new ParameterSampler(432, new SamplingOptions(SamplingPolicy.PREFERRED));
        var range = new DoubleRange(0, OptionalDouble.of(.1), 1);
        int n = 60_000; double sum = 0; int belowMode = 0;
        for (int i = 0; i < n; i++) { double v = t.sampleDouble(range); sum += v; if (v < .1) belowMode++; }
        check(Math.abs(sum / n - 1.1 / 3) < .006, "triangular asymmetric mean");
        check(Math.abs(belowMode / (double) n - .1) < .006, "triangular CDF at mode");
        t = new ParameterSampler(432, new SamplingOptions(SamplingPolicy.UNIFORM));
        int[] histogram = new int[7]; sum = 0;
        for (int i = 0; i < n; i++) { sum += t.sampleDouble(range); histogram[t.sampleInteger(new IntRange(0, OptionalInt.of(2), 6))]++; }
        check(Math.abs(sum / n - .5) < .006, "uniform mean");
        for (int count : histogram) check(Math.abs(count / (double) n - 1.0 / 7) < .006, "inclusive uniform integer bins");
        // Verify fallback without a preferred mode.
        t = new ParameterSampler(432, SamplingOptions.defaults()); sum = 0;
        for (int i = 0; i < n; i++) sum += t.sampleDouble(new DoubleRange(0, OptionalDouble.empty(), 1));
        check(Math.abs(sum / n - .5) < .006, "missing preference fallback");
        var categories = new EnumMap<DeadPixelEffect.ColorMode, Integer>(DeadPixelEffect.ColorMode.class);
        var axes = new int[4]; int noiseTrue = 0, positive = 0; double anglesNearZero = 0;
        for (int i = 0; i < 12000; i++) {
            long seed = i * 7_777_777L;
            var dead = EffectParameterPolicies.DEAD_PIXEL.sampleParameters(seed);
            categories.merge(dead.colorMode(), 1, Integer::sum);
            var chroma = EffectParameterPolicies.CHROMA_SUBSAMPLING.sampleParameters(seed, SamplingPolicy.UNIFORM);
            axes[(chroma.horizontalSpacingFraction() > 0 ? 1 : 0) | (chroma.verticalSpacingFraction() > 0 ? 2 : 0)]++;
            if (EffectParameterPolicies.NOISE.sampleParameters(seed).allowColorBlocks()) noiseTrue++;
            if (EffectParameterPolicies.VHS_ROLL.sampleParameters(seed).rollCyclesPerSecond() > 0) positive++;
            double angle = EffectParameterPolicies.RGB_SPLIT.sampleParameters(seed).directionDegrees();
            if (angle <= 90 || angle >= 270) anglesNearZero++;
        }
        check(categories.size() == 3 && Math.abs(categories.get(DeadPixelEffect.ColorMode.MIXED) / 12000.0 - .7) < .025, "preferred probability");
        check(axes[0] == 0, "no inactive chroma");
        for (int i = 1; i <= 3; i++) check(Math.abs(axes[i] / 12000.0 - 1.0 / 3) < .025, "axis probability");
        check(Math.abs(noiseTrue / 12000.0 - .5) < .025 && Math.abs(positive / 12000.0 - .5) < .025, "unbiased choices");
        check(Math.abs(anglesNearZero / 12000 - .75) < .025, "wrapped triangular angle");
        // Every category is reachable; test each typed accessor independently.
        reachable(EffectParameterPolicies.DEAD_PIXEL, DeadPixelEffect.Parameters::colorMode, 3);
        reachable(EffectParameterPolicies.BLOCK_CORRUPTION, BlockCorruptionEffect.Parameters::mode, 4);
        reachable(EffectParameterPolicies.VHS_ROLL, VHSRollEffect.Parameters::edgeShape, 2);
        reachable(EffectParameterPolicies.JITTER, JitterEffect.Parameters::mode, 3);
        reachable(EffectParameterPolicies.SIGNAL_DROPOUT, SignalDropoutEffect.Parameters::mode, 4);
        reachable(EffectParameterPolicies.CHROMATIC_SMEAR, ChromaticSmearEffect.Parameters::direction, 5);
        reachable(EffectParameterPolicies.PIXEL_SORT, PixelSortEffect.Parameters::axis, 2);
        reachable(EffectParameterPolicies.PIXEL_SORT, PixelSortEffect.Parameters::metric, 2);
        reachable(EffectParameterPolicies.PIXEL_SORT, PixelSortEffect.Parameters::order, 2);
        reachable(EffectParameterPolicies.BIT_DEPTH_REDUCTION, BitDepthReductionEffect.Parameters::mode, 2);
        reachable(EffectParameterPolicies.BIT_DEPTH_REDUCTION, BitDepthReductionEffect.Parameters::dither, 2);
        reachable(EffectParameterPolicies.CHROMA_SUBSAMPLING, ChromaSubsamplingEffect.Parameters::mode, 2);
        reachable(EffectParameterPolicies.WAVE_DISTORTION, WaveDistortionEffect.Parameters::axis, 3);
        reachable(EffectParameterPolicies.WAVE_DISTORTION, WaveDistortionEffect.Parameters::edgeBehavior, 2);
        reachable(EffectParameterPolicies.COMPRESSION_ARTIFACT, CompressionArtifactEffect.Parameters::mode, 2);
        var exactScan = EffectParameterPolicies.SCANLINES.sampleParameters(123, SamplingPolicy.EXACT_PREFERRED);
        if (!exactScan.randomizeDarkness() || !exactScan.transitionLines()
                || EffectParameterPolicies.NOISE.sampleParameters(123, SamplingPolicy.EXACT_PREFERRED).allowColorBlocks()) {
            throw new AssertionError("Exact Boolean fallback policy");
        }
        reachable(EffectParameterPolicies.SCANLINES, ScanLineEffect.Parameters::randomizeDarkness, 2);
        reachable(EffectParameterPolicies.SCANLINES, ScanLineEffect.Parameters::transitionLines, 2);
        reachable(EffectParameterPolicies.NOISE, NoiseEffect.Parameters::allowColorBlocks, 2);
        var base = VoronoiMorphParameters.defaults();
        for (var policy : SamplingPolicy.values()) {
            for (int i = 0; i < 100; i++) {
                var p = VoronoiMorphSampling.createParametersWithSampledProximity(base, i * 99991L, new SamplingOptions(policy));
                check(p.proximity() >= 0 && p.proximity() <= .25, "morph proximity");
                check(p.equals(new VoronoiMorphParameters(base.cellBudget(), base.fit(), base.strategy(),
                        p.proximity(), base.swapsPerCell(), base.attraction(), base.repulsion(), base.alignment())), "morph changed other settings");
            }
        }
    }

    /** Checks that sampling can produce the expected number of distinct category values.
     * @param profile typed parameter policy under test
     * @param accessor category accessor for sampled parameters
     * @param count expected distinct category count
     * @param <P> effect parameter type
     * @param <C> category value type
     */
    private static <P, C> void reachable(EffectParameterPolicy<P> profile, Function<P,C> accessor, int count) {
        for (var policy : List.of(SamplingPolicy.UNIFORM, SamplingPolicy.PREFERRED)) {
            Set<C> found = new HashSet<>();
            for (int i = 0; i < 2000; i++) found.add(accessor.apply(profile.sampleParameters(i * 1_000_003L, policy)));
            check(found.size() == count, profile.getName() + " category unreachable");
        }
    }

    /** Checks that structural parameters remain fixed throughout automatically generated trajectories.
     */
    private static void fixedStructures() {
        var times = List.of(0.0, 1.0, 2.0, 3.0);
        for (var profile : EffectParameterPolicies.getAllParameterPolicies().stream()
                .filter(candidate -> !candidate.getDefinition().requiresPreparation()).toList()) verifyFixed(profile, times);
        var scan = EffectParameterPolicies.SCANLINES.createParameterTrajectory(124, times);
        var s = scan.evaluateParametersAtTime(0);
        for (var k : scan.keyframes()) {
            var p = k.value();
            check(p.nominalScanlineCount() == s.nominalScanlineCount() && p.thicknessFraction() == s.thicknessFraction()
                    && p.randomizeDarkness() == s.randomizeDarkness() && p.transitionLines() == s.transitionLines(), "fixed scan geometry");
        }
        var wave = EffectParameterPolicies.WAVE_DISTORTION.createParameterTrajectory(124, times);
        for (var k : wave.keyframes()) check(k.value().temporalFrequencyHz() == wave.evaluateParametersAtTime(0).temporalFrequencyHz(), "fixed phase rate");
        var depth = EffectParameterPolicies.BIT_DEPTH_REDUCTION.createParameterTrajectory(124, times);
        for (var k : depth.keyframes()) check(k.value().equals(depth.evaluateParametersAtTime(0)), "fixed discrete bit-depth");
    }

    /** Checks structural stability at each supplied keyframe time.
     * @param profile typed parameter policy under test
     * @param times keyframe times in seconds
     * @param <P> effect parameter type
     */
    private static <P> void verifyFixed(EffectParameterPolicy<P> profile, List<Double> times) {
        var curve = profile.createParameterTrajectory(124, times);
        // At zero activation all strength fields are eliminated; structural configuration must be identical.
        P structure = profile.calculateActivatedParameters(curve.evaluateParametersAtTime(0), 0);
        for (var k : curve.keyframes()) check(profile.calculateActivatedParameters(k.value(), 0).equals(structure), "structure drift " + profile.getName());
    }

    /** Checks rejection of invalid generator and temporal inputs.
     */
    private static void invalidInputs() {
        rejects(() -> new SamplingOptions(SamplingPolicy.PREFERRED, Double.NaN));
        rejects(() -> new SamplingOptions(SamplingPolicy.PREFERRED, 1.01));
        var p = EffectParameterPolicies.RGB_SPLIT;
        var sample = p.sampleParameters(1);
        rejects(() -> p.calculateActivatedParameters(sample, -.1));
        rejects(() -> p.calculateActivatedParameters(sample, Double.NaN));
        check(p.calculateActivatedParameters(new RGBSplitEffect.Parameters(0, 0), 1).shiftFraction() == 0, "manual zero shift");
        rejects(() -> p.createParameterTrajectory(1, List.of()));
        rejects(() -> p.createParameterTrajectory(1, List.of(1.0, 1.0)));
        rejects(() -> p.createParameterTrajectory(1, List.of(1.0, 0.0)));
        rejects(() -> p.createParameterTrajectory(1, List.of(Double.NaN)));
        rejects(() -> p.createParameterTrajectory(1, List.of(-.1)));
        rejects(() -> p.createParameterTrajectory(1, List.of(0.0)).evaluateParametersAtTime(Double.POSITIVE_INFINITY));
        check(p.createConstantTrajectory(new RGBSplitEffect.Parameters(.5, 0)).evaluateParametersAtTime(1).shiftFraction() == .5, "manual constant outside artistic range");
        verifyTrajectoryOwnership(p);
        verifyActivationBoundaries();
        check(EffectStackRecommendations.recommendedSimultaneousEffectCount(EffectStackRecommendations.Intensity.TYPICAL).maximum().orElseThrow() == 3
                && EffectStackRecommendations.recommendedSimultaneousEffectCount(EffectStackRecommendations.Intensity.EXTREME).maximum().isEmpty(), "stack advice");
    }

    /** Checks that trajectory construction snapshots caller-owned keyframe lists.
     * @param p RGB split parameter policy
     */
    private static void verifyTrajectoryOwnership(EffectParameterPolicy<RGBSplitEffect.Parameters> p) {
        var a = new ArrayList<>(List.of(new Keyframe<>(0, new RGBSplitEffect.Parameters(.01, 0), InterpolationMode.SMOOTH),
                new Keyframe<>(1, new RGBSplitEffect.Parameters(.05, 0), InterpolationMode.SMOOTH)));
        var curve = p.createParameterTrajectory(a);
        a.clear();
        check(curve.keyframes().size() == 2, "immutable keyframe copy");
        var hold = p.createParameterTrajectory(curve.keyframes().stream().map(frame ->
                new Keyframe<>(frame.seconds(), frame.value(), InterpolationMode.HOLD)).toList());
        check(hold.evaluateParametersAtTime(.99).equals(hold.keyframes().getFirst().value()), "HOLD jump remains allowed");
    }

    /** Checks activation at exact starts, ends and neighboring times.
     */
    private static void verifyActivationBoundaries() {
        var ramp = new ActivationCurve(List.of(new Keyframe<Double>(0, 0.0, InterpolationMode.SMOOTH),
                new Keyframe<Double>(1, 1.0, InterpolationMode.HOLD), new Keyframe<Double>(2, 1.0, InterpolationMode.HOLD)));
        check(ramp.evaluateActivationStrengthAtTime(.5) == .5 && ramp.evaluateActivationStrengthAtTime(-1) == 0 && ramp.evaluateActivationStrengthAtTime(3) == 1, "activation curve");
        rejects(() -> new ActivationCurve(List.of(new Keyframe<Double>(0, 2.0, InterpolationMode.LINEAR))));
        rejects(() -> new ActivationCurve(List.of()));
        var burst = new ActivationCurve(List.of(new Keyframe<Double>(0, 0.0, InterpolationMode.HOLD),
                new Keyframe<Double>(1, 1.0, InterpolationMode.HOLD)));
        check(burst.evaluateActivationStrengthAtTime(.999) == 0 && burst.evaluateActivationStrengthAtTime(1) == 1, "burst boundary");
    }

    /** Checks deterministic ordered stack replay from the same source and configuration.
     * @param source source fixture
     */
    private static void stackReplay(BufferedImage source) {
        var steps = new ArrayList<EffectStep<?>>();
        int i = 0;
        for (var profile : EffectParameterPolicies.getAllParameterPolicies().stream()
                .filter(candidate -> !candidate.getDefinition().requiresPreparation()).toList()) steps.add(generatedStep(profile, ++i * 1000003L));
        steps.add(generatedStep(EffectParameterPolicies.RGB_SPLIT, 87234));

        same(EffectPipeline.apply(source, steps), EffectPipeline.apply(source, steps), "all generated profiles plus duplicate");
        replays++;
    }

    /** Constructs a typed ordinary effect step from a seeded policy sample.
     * @param profile typed parameter policy under test
     * @param seed deterministic seed
     * @param <P> effect parameter type
     * @return typed executable step
     */
    private static <P> EffectStep<P> generatedStep(EffectParameterPolicy<P> profile, long seed) {
        return EffectStepFactory.createEffectStepFromExplicitParameters(profile, profile.sampleParameters(seed), .8, new EffectContext(seed + 99, .8), EffectRegion.FULL_IMAGE);
    }
    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param image image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage image) { return image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth()); }
    /** Checks the reference and rendered images for exact pixel equality.
     * @param a first reference input
     * @param b second comparison input
     * @param label diagnostic identifying the case
     */
    private static void same(BufferedImage a, BufferedImage b, String label) {
        check(a.getWidth() == b.getWidth() && a.getHeight() == b.getHeight(), label + " dimensions");
        check(Arrays.equals(pixels(a), pixels(b)), label);
    }
    /** Fails the verification immediately when its condition is false.
     * @param condition assertion result
     * @param label diagnostic identifying the case
     */
    private static void check(boolean condition, String label) { if (!condition) throw new AssertionError(label); }
    /** Requires the supplied invalid operation to throw IllegalArgumentException.
     * @param r operation expected to fail
     */
    private static void rejects(Runnable r) {
        try { r.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Expected rejection");
    }
}
