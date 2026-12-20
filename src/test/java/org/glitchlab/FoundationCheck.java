package org.glitchlab;

import org.glitchlab.api.*;
import org.glitchlab.effects.*;
import org.glitchlab.thresholds.*;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.concurrent.*;

/** Executable regression checks; failures throw AssertionError. */
public final class FoundationCheck {
    /** Prevents construction of this static verification utility. */
    private FoundationCheck() { }
    /** Fixed seed and elapsed time for repeatable comparisons. */
    private static final EffectContext CONTEXT = new EffectContext(4172, 1.25);
    /** Scanline renderer under test. */
    private static final ScanLineEffect SCAN = new ScanLineEffect();
    /** Block-noise renderer under test. */
    private static final NoiseEffect NOISE = new NoiseEffect();
    /** Horizontal tear renderer under test. */
    private static final HorizontalTearEffect TEAR = new HorizontalTearEffect();
    /** Representative scanline settings. */
    private static final ScanLineEffect.Parameters SP = new ScanLineEffect.Parameters(20, .65, 100/255.0, true, true);
    /** Representative block-noise settings. */
    private static final NoiseEffect.Parameters NP = new NoiseEffect.Parameters(20, .6, 25/255.0, true, 1);
    /** Representative horizontal tear settings. */
    private static final HorizontalTearEffect.Parameters TP = new HorizontalTearEffect.Parameters(20, .8, .2, .3, HorizontalTearEffect.DisplacementProfile.DECREASING);

    /** Runs the complete foundation suite, including all registered regression groups.
     * @param args unused command-line arguments
     * @throws Exception if verification setup or execution fails
     */
    public static void main(String[] args) throws Exception {
        invalidParameters();
        ownershipAndTypes();
        scanGeometry();
        persistentNoise();
        temporal();
        composition();
        extremes();
        thresholds();
        org.glitchlab.app.ParameterGuidanceCheck.run();
        org.glitchlab.app.FinalImplementationCheck.run();
        org.glitchlab.app.ReviewCheck.run();
        org.glitchlab.app.GuidedConsoleCheck.run();
        org.glitchlab.app.CLIPathCheck.run();
        org.glitchlab.app.AdvancedRecipeBuilderCheck.run();
        org.glitchlab.app.MorphTimingCheck.run();
        org.glitchlab.review.ScanlineCheck.run();
        org.glitchlab.review.ApprovedRenderCheck.run();
        org.glitchlab.review.NoiseTransparencyCheck.run();
        org.glitchlab.review.RGBSplitCheck.run();
        org.glitchlab.review.DeadPixelCheck.run();
        org.glitchlab.review.BlockCorruptionCheck.run();
        org.glitchlab.review.VHSRollCheck.run();
        org.glitchlab.review.JitterCheck.run();
        org.glitchlab.review.SignalDropoutCheck.run();
        org.glitchlab.review.ChromaticSmearCheck.run();
        org.glitchlab.review.PixelSortCheck.run();
        org.glitchlab.review.BitDepthReductionCheck.run();
        org.glitchlab.review.ChromaSubsamplingCheck.run();
        org.glitchlab.review.WaveDistortionCheck.run();
        org.glitchlab.review.CompressionArtifactCheck.run();
        org.glitchlab.internal.morph.AssignmentCheck.run();
        org.glitchlab.internal.morph.ColorAssignmentMathCheck.run();
        org.glitchlab.internal.morph.MotionCheck.run();
        org.glitchlab.internal.morph.SpatialMotionCheck.run();
        org.glitchlab.api.morph.MorphApiCheck.run();
        org.glitchlab.internal.morph.HardeningCheck.run();
        org.glitchlab.internal.morph.PreparationCheck.run();
        org.glitchlab.app.ExportHardeningCheck.run();
        org.glitchlab.app.RecipeExportCheck.run();
        org.glitchlab.app.ImageSourceCheck.run();
        org.glitchlab.app.GeneratedExperimentCheck.run();
        org.glitchlab.api.generation.GenerationCheck.run();
        org.glitchlab.api.generation.TemporalCurveCheck.run();
        org.glitchlab.api.generation.FrequencyIntegrationCheck.run();
        org.glitchlab.api.generation.PreparedRendererBindingCheck.run();
        org.glitchlab.api.morph.ComposedVoronoiCheck.run();
        org.glitchlab.api.recipe.RecipePreparationCheck.run();
        org.glitchlab.api.recipe.RecipeJsonCheck.run();
        org.glitchlab.api.generation.GenerationPolicyCheck.run();
        additionalApprovedThresholds();
        IndependentContractCheck.run();
        org.glitchlab.internal.SharedMathematicsCheck.run();
        org.glitchlab.app.UnifiedTrajectoryCheck.run();
        org.glitchlab.api.generation.ArtisticSamplingCheck.run();
        System.out.println("All foundation checks passed.");
    }

    /** Checks the approved artistic ranges and preferred settings for the later effects.
     */
    private static void additionalApprovedThresholds() {
        var dead = new DeadPixelThresholds();
        check(dead.pixelDamageProbability().equals(new DoubleRange(.001, OptionalDouble.of(.006), .0375)), "dead pixel density profile");
        check(dead.damagedRows().equals(new IntRange(0, OptionalInt.of(2), 6)), "dead pixel row profile");
        check(dead.damagedColumns().equals(new IntRange(0, OptionalInt.of(2), 6)), "dead pixel column profile");
        check(dead.preferredColorMode() == DeadPixelEffect.ColorMode.MIXED, "dead pixel palette profile");
        var compression = new CompressionArtifactThresholds();
        check(compression.blockSizeFraction().equals(new DoubleRange(.02, OptionalDouble.of(.04), .08)), "compression block profile");
        check(compression.severity().equals(new DoubleRange(.10, OptionalDouble.of(.40), 1)), "compression severity profile");
        check(compression.preferredMode() == CompressionArtifactEffect.Mode.FULL_COLOR, "compression default");
        var smear = new ChromaticSmearThresholds();
        check(smear.lengthFraction().equals(new DoubleRange(.03, OptionalDouble.of(.08), .18)), "smear length profile");
        check(smear.strength().equals(new DoubleRange(.35, OptionalDouble.of(.85), 1)), "smear strength profile");
        check(smear.preferredDirection() == ChromaticSmearEffect.Direction.RIGHT, "smear direction profile");
        var depth = new BitDepthReductionThresholds();
        check(depth.bitsPerComponent(BitDepthReductionEffect.Mode.RGB)
                .equals(new IntRange(2, OptionalInt.of(3), 4)), "RGB bit depth profile");
        check(depth.bitsPerComponent(BitDepthReductionEffect.Mode.LUMA)
                .equals(new IntRange(1, OptionalInt.of(3), 4)), "LUMA bit depth profile");
        check(depth.preferredMode() == BitDepthReductionEffect.Mode.RGB
                && !depth.preferredDither(), "bit depth categorical preferences");
        var chroma = new ChromaSubsamplingThresholds();
        check(chroma.activeSpacingFraction().equals(new DoubleRange(.04, OptionalDouble.of(.10), .16)), "chroma spacing profile");
        check(chroma.strength().equals(new DoubleRange(.50, OptionalDouble.of(.85), 1)), "chroma strength profile");
        check(chroma.preferredMode() == ChromaSubsamplingEffect.Mode.SHARP, "chroma reconstruction preference");
        var wave = new WaveDistortionThresholds();
        check(wave.amplitudeFraction().equals(new DoubleRange(.02, OptionalDouble.of(.05), .07)), "wave amplitude profile");
        check(wave.spatialCycles().equals(new DoubleRange(1, OptionalDouble.of(2), 4)), "wave spatial profile");
        check(wave.frequencyMagnitudeHz().equals(new DoubleRange(.15, OptionalDouble.of(.50), 1)), "wave speed profile");
        check(wave.preferredAxis() == WaveDistortionEffect.Axis.HORIZONTAL
                && wave.preferredEdgeBehavior() == WaveDistortionEffect.EdgeBehavior.RETAINED, "wave categorical preferences");
    }

    /** Checks that technically invalid effect parameter records are rejected.
     */
    private static void invalidParameters() {
        rejects(() -> new EffectContext(1, Double.NaN));
        rejects(() -> new EffectContext(1, Double.POSITIVE_INFINITY));
        rejects(() -> new EffectContext(1, -1));
        rejects(() -> new ScanLineEffect.Parameters(1,  Double.NaN, 5/255.0,  false,  false));
        rejects(() -> new ScanLineEffect.Parameters(0,  .5, 5/255.0,  false,  false));
        rejects(() -> new ScanLineEffect.Parameters(1,  .5, 256/255.0,  false,  false));
        rejects(() -> new EffectRegion(0, .8, 1, .2));
        rejects(() -> new NoiseEffect.Parameters(1, Double.NEGATIVE_INFINITY, 1/255.0, true, 1));
        rejects(() -> new NoiseEffect.Parameters(1, 1.01, 1/255.0, false, 1));
        for (double blend : new double[]{Double.NaN, Double.POSITIVE_INFINITY, -.1, 1.1})
            rejects(() -> new NoiseEffect.Parameters(1, .5, 1/255.0, false, blend));
        rejects(() -> new HorizontalTearEffect.Parameters(1, 1, Double.NaN, 1, HorizontalTearEffect.DisplacementProfile.DECREASING));
        for (double invalid : new double[]{Double.NaN, Double.POSITIVE_INFINITY, -.1, 1.1})
            rejects(() -> new HorizontalTearEffect.Parameters(1, 1, .5, invalid, HorizontalTearEffect.DisplacementProfile.DECREASING));
        System.out.println("Parameter validation passed");
    }

    /** Checks rendering across image layouts without modifying or aliasing source pixels.
     */
    private static void ownershipAndTypes() {
        for (int type : new int[]{BufferedImage.TYPE_INT_ARGB, BufferedImage.TYPE_INT_ARGB_PRE,
                BufferedImage.TYPE_3BYTE_BGR, BufferedImage.TYPE_BYTE_GRAY, BufferedImage.TYPE_BYTE_INDEXED}) {
            BufferedImage image = sample(80, 60, type);
            int[] original = pixels(image);
            List<BufferedImage> results = List.of(SCAN.apply(image, SP, CONTEXT), NOISE.apply(image, NP, CONTEXT),
                    TEAR.apply(image, TP, CONTEXT), EffectPipeline.apply(image, List.of()));
            for (BufferedImage result : results) {
                check(result.getType() == BufferedImage.TYPE_INT_ARGB, "output type");
                check(result.getWidth() == 80 && result.getHeight() == 60, "size");
                check(result.getRaster().getDataBuffer() != image.getRaster().getDataBuffer(), "shared storage");
                result.setRGB(0, 0, 0x12345678);
                check(Arrays.equals(original, pixels(image)), "input modified");
            }
            same(image, SCAN.apply(image, new ScanLineEffect.Parameters(10,  .5, 0/255.0,  true,  true), CONTEXT));
            same(image, NOISE.apply(image, new NoiseEffect.Parameters(10, 0, 100/255.0, true, 1), CONTEXT));
            same(image, NOISE.apply(image, new NoiseEffect.Parameters(10, 1, 100/255.0, true, 0), CONTEXT));
            same(image, TEAR.apply(image, new HorizontalTearEffect.Parameters(10, 1, 0, 1, HorizontalTearEffect.DisplacementProfile.DECREASING), CONTEXT));
        }
        BufferedImage parent = sample(90, 70, BufferedImage.TYPE_INT_ARGB);
        BufferedImage child = parent.getSubimage(5, 5, 80, 60);
        same(child, EffectPipeline.apply(child, List.of()));
        for (BufferedImage result : List.of(SCAN.apply(child, SP, CONTEXT), NOISE.apply(child, NP, CONTEXT))) {
            int[] before = pixels(child), after = pixels(result);
            for (int i = 0; i < before.length; i++) check((before[i] >>> 24) == (after[i] >>> 24), "alpha changed");
        }
        System.out.println("Image ownership, types, subimages, transparency and zero effects passed");
    }

    /** Checks scanline geometry and row-level coverage.
     */
    private static void scanGeometry() {
        BufferedImage image = new BufferedImage(10, 396, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 396; y++) for (int x = 0; x < 10; x++) image.setRGB(x, y, 0xffffffff);
        BufferedImage full = SCAN.apply(image, new ScanLineEffect.Parameters(120,  .25, 100/255.0,  false,  false), CONTEXT);
        int lines = 0;
        boolean previousDark = false;
        for (int y = 0; y < 396; y++) {
            boolean dark = full.getRGB(0, y) != 0xffffffff;
            if (dark && !previousDark) lines++;
            previousDark = dark;
        }
        check(lines == 120, "nominal scanline count: " + lines);
        BufferedImage partial = new EffectStep<>(SCAN, new ScanLineEffect.Parameters(120, 1, 100/255.0, true, true), CONTEXT, new EffectRegion(0, .2, 1, .8)).apply(image);
        for (int y = 0; y < 396; y++) if (y < (int)(396*.2) || y >= (int)Math.ceil(396*.8)) {
            check(partial.getRGB(0, y) == 0xffffffff, "region leaked");
        }
        System.out.println("Scanline count and region clipping passed");
    }

    /** Checks deterministic block noise across repeated and changed render contexts.
     */
    private static void persistentNoise() {
        BufferedImage image = sample(80, 60, BufferedImage.TYPE_INT_ARGB);
        BufferedImage low = NOISE.apply(image, new NoiseEffect.Parameters(10, .3, 25/255.0, true, 1), CONTEXT);
        BufferedImage high = NOISE.apply(image, new NoiseEffect.Parameters(10, .7, 25/255.0, true, 1), CONTEXT);
        int[] a = pixels(image), b = pixels(low), c = pixels(high);
        int affected = 0;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) {
            affected++;
            check(b[i] == c[i], "existing block regenerated");
        }
        check(affected > 0, "noise experiment lacked affected pixels");
        check(!Arrays.equals(b, c), "coverage had no effect");
        System.out.println("Persistent noise activation passed: " + affected + " changed pixels retained exactly");
    }

    /** Checks deterministic temporal rendering and changing elapsed-time behavior.
     * @throws Exception if verification setup or execution fails
     */
    private static void temporal() throws Exception {
        BufferedImage image = sample(240, 160, BufferedImage.TYPE_INT_ARGB);

        List<EffectStep<?>> a = stack(CONTEXT);
        BufferedImage baseline = EffectPipeline.apply(image, a);
        EffectPipeline.apply(image, stack(new EffectContext(4172, 20)));
        same(baseline, EffectPipeline.apply(image, a));
        check(!Arrays.equals(pixels(baseline), pixels(EffectPipeline.apply(image, stack(new EffectContext(4173, 1.25))))), "seed ignored");
        check(!Arrays.equals(pixels(baseline), pixels(EffectPipeline.apply(image, stack(new EffectContext(4172, 1.75))))), "time ignored");
        same(EffectPipeline.apply(image, stack(new EffectContext(4172, 45 / 30.0))),
                EffectPipeline.apply(image, stack(new EffectContext(4172, 90 / 60.0))));
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            List<Callable<BufferedImage>> tasks = new ArrayList<>();
            for (int i = 0; i < 12; i++) tasks.add(() -> EffectPipeline.apply(image, a));
            for (var future : pool.invokeAll(tasks)) same(baseline, future.get());
        }
        System.out.println("Seed, time, frame-rate equivalence, out-of-order and concurrent rendering passed");
    }

    /** Creates the representative ordered stack at the supplied render context.
     * @param context deterministic renderer context
     * @return ordered executable steps
     */
    private static List<EffectStep<?>> stack(EffectContext context) {
        return List.of(new EffectStep<>(SCAN, SP, context, new EffectRegion(0, .2, 1, .8)), new EffectStep<>(NOISE, NP, context),
                new EffectStep<>(TEAR, TP, context), new EffectStep<>(TEAR, TP, new EffectContext(987, .3)));
    }

    /** Checks pipeline composition against sequential application and empty-stack ownership.
     */
    private static void composition() {

        BufferedImage source = sample(120, 80, BufferedImage.TYPE_INT_ARGB);
        List<EffectStep<?>> steps = stack(CONTEXT);
        BufferedImage sequential = source;
        for (EffectStep<?> step : steps) sequential = step.apply(sequential);
        same(sequential, EffectPipeline.apply(source, steps));
        List<EffectStep<?>> reverse = new ArrayList<>(steps);
        Collections.reverse(reverse);
        check(!Arrays.equals(pixels(sequential), pixels(EffectPipeline.apply(source, reverse))), "order ignored");
        BufferedImage before = NOISE.apply(source, NP, CONTEXT);
        TEAR.apply(source, TP, new EffectContext(99, .5));
        same(before, NOISE.apply(source, NP, CONTEXT));
        System.out.println("Ordered stacking, duplicate instances and independent effects passed");
    }

    /** Exercises tiny and extreme-aspect image dimensions.
     */
    private static void extremes() {
        for (int[] size : new int[][]{{1, 1}, {1, 100}, {100, 1}, {3, 7}}) {
            BufferedImage image = sample(size[0], size[1], BufferedImage.TYPE_INT_ARGB);
            SCAN.apply(image, new ScanLineEffect.Parameters(Integer.MAX_VALUE,  1, 255/255.0,  true,  true), CONTEXT);
            NOISE.apply(image, new NoiseEffect.Parameters(Integer.MAX_VALUE, 1, 255/255.0, true, 1), CONTEXT);
            TEAR.apply(image, new HorizontalTearEffect.Parameters(Integer.MAX_VALUE, 1, 1, 1, HorizontalTearEffect.DisplacementProfile.DECREASING), CONTEXT);
        }
        System.out.println("Small and extreme-aspect images passed");
    }

    /** Checks the threshold values against their approved artistic specifications.
     */
    private static void thresholds() {
        var scan = new ScanLineThresholds();
        check(scan.nominalScanlineCount().equals(new IntRange(80, OptionalInt.of(120), 170)), "approved scanline count");
        check(scan.darkness().equals(new DoubleRange(30/255.0, OptionalDouble.of(50/255.0), 150/255.0)), "approved scanline alpha");
        check(scan.minimumRegionHeight() == .10, "approved scanline minimum region");
        check(scan.randomizeDarkness() == BooleanPreference.EQUAL
                && scan.transitionLines() == BooleanPreference.EQUAL, "approved scanline switches");
        for (int lines : new int[]{80, 120, 129, 130, 131, 170}) {
            var range = scan.thickness(lines);
            check(range.minimum() == (lines < 130 ? .30 : .45)
                    && range.preferred().orElseThrow() == (lines < 130 ? .45 : .60)
                    && range.maximum() == .75, "approved thickness bounds at " + lines);
        }
        var noise = new NoiseThresholds();
        check(noise.blockRowCount().equals(new IntRange(80, OptionalInt.of(120), 175)), "approved noise count");
        check(noise.maxBrightnessChange().equals(new DoubleRange(15/255.0, OptionalDouble.of(25/255.0), 85/255.0)), "approved noise intensity");
        check(noise.blockActivationProbability().equals(new DoubleRange(.10, OptionalDouble.of(.30), .70)), "approved coverage");
        check(noise.blendStrength().equals(new DoubleRange(.35, OptionalDouble.of(.65), 1)), "approved blend");
        check(noise.allowColorBlocks() == BooleanPreference.EQUAL, "approved color preference");
        var tear = new HorizontalTearThresholds();
        check(tear.maxShiftFraction().equals(new DoubleRange(.01, OptionalDouble.of(.03), .10)), "approved shift");
        check(tear.maxTearHeightFraction().equals(new DoubleRange(.05, OptionalDouble.of(1.0 / 6), .50)), "approved height");
        check(tear.tearStartProbability().equals(new DoubleRange(.025, OptionalDouble.of(.10), .20)), "approved probability");
        check(tear.nominalBandCount().equals(new IntRange(30, OptionalInt.of(60), 120)), "approved bands");
        var rgb = new RGBSplitThresholds();
        check(rgb.shiftFraction().equals(new DoubleRange(.01, OptionalDouble.of(.02), .05)), "approved RGB shift");
        check(rgb.directionDegrees().equals(new DoubleRange(0, OptionalDouble.of(0), 360)), "approved RGB direction");
        var dead = new DeadPixelThresholds();
        check(dead.pixelDamageProbability().equals(new DoubleRange(.001, OptionalDouble.of(.006), .0375)), "approved dead-pixel density");
        var block = new BlockCorruptionThresholds();
        check(block.blockSizeFraction().equals(new DoubleRange(.05, OptionalDouble.of(.10), .25)), "approved block size");
        check(block.blockActivationProbability().equals(new DoubleRange(.10, OptionalDouble.of(.30), .75)), "approved block coverage");
        check(block.maxShiftFraction().equals(new DoubleRange(.05, OptionalDouble.of(.20), .50)), "approved block displacement");
        check(block.preferredMode() == BlockCorruptionEffect.Mode.MIXED, "approved block mode");
        var vhs = new VHSRollThresholds();
        check(vhs.bandHeightFraction().equals(new DoubleRange(.10, OptionalDouble.of(.25), .50)), "approved VHS height");
        check(vhs.shiftFraction().equals(new DoubleRange(.03, OptionalDouble.of(.12), .25)), "approved VHS displacement");
        check(vhs.frequencyMagnitudeHz().equals(new DoubleRange(.15, OptionalDouble.of(.50), 1.25)), "approved VHS speed");
        check(vhs.preferredShape() == VHSRollEffect.EdgeShape.TAPERED, "approved VHS shape");
        var dropout = new SignalDropoutThresholds();
        check(dropout.bandHeightFraction().equals(new DoubleRange(.025, OptionalDouble.of(.075), .20)), "approved dropout height");
        check(dropout.bandActivationProbability().equals(new DoubleRange(.15, OptionalDouble.of(.35), .75)), "approved dropout coverage");
        check(dropout.strength().equals(new DoubleRange(.35, OptionalDouble.of(.70), 1)), "approved dropout strength");
        check(dropout.preferredMode() == SignalDropoutEffect.Mode.MIXED, "approved dropout palette");
        var jitter = new JitterThresholds();
        check(jitter.maxShiftFraction().equals(new DoubleRange(.01, OptionalDouble.of(.03), .08)), "approved jitter displacement");
        check(jitter.frequencyHz().equals(new DoubleRange(2, OptionalDouble.of(4), 8)), "approved jitter frequency");
        check(jitter.preferredMode() == JitterEffect.Mode.HORIZONTAL, "approved jitter mode");
        new JitterEffect.Parameters(.12, 10, JitterEffect.Mode.WRAPPED); // valid outside artistic bounds
        new BlockCorruptionEffect.Parameters(.30, .90, .60, BlockCorruptionEffect.Mode.MIXED); // valid outside artistic bounds
        new DeadPixelEffect.Parameters(.04, 0, 0, DeadPixelEffect.ColorMode.MIXED); // valid manual setting outside artistic range
        new RGBSplitEffect.Parameters(.005, 45); // valid manual setting outside approved shift bounds
        new ScanLineEffect.Parameters(120,  .9, 220/255.0,  false,  false); // outside artistic ranges, technically valid
        var sort = new PixelSortThresholds();
        check(sort.maxRunFraction().equals(new DoubleRange(.10, OptionalDouble.of(.40), 1)), "approved sort cap");
        check(sort.runActivationProbability().equals(new DoubleRange(1, OptionalDouble.of(1), 1)), "approved sort coverage");
        check(sort.narrowWindow().equals(new PixelSortThresholds.LumaWindow(.25, .75))
                && sort.preferredWindow().equals(new PixelSortThresholds.LumaWindow(.15, .85))
                && sort.unrestrictedWindow().equals(new PixelSortThresholds.LumaWindow(0, 1)), "approved sort windows");
        check(sort.preferredAxis() == PixelSortEffect.Axis.HORIZONTAL
                && sort.preferredMetric() == PixelSortEffect.Metric.LUMA
                && sort.preferredOrder() == PixelSortEffect.Order.ASCENDING, "approved sort defaults");
        new PixelSortEffect.Parameters(sort.preferredAxis(), sort.preferredMetric(), sort.preferredOrder(), 0, 1, .05, .10, 1);
        rejects(() -> new PixelSortThresholds.LumaWindow(.8, .2));
        System.out.println("Artistic/technical threshold separation passed");
    }

    /** Builds a deterministic image fixture with the requested raster dimensions.
     * @param width width in pixels
     * @param height height in pixels
     * @param type BufferedImage raster type
     * @return independent fixture image
     */
    private static BufferedImage sample(int width, int height, int type) {
        BufferedImage image = new BufferedImage(width, height, type);
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            image.setRGB(x, y, ((x * 13 + y * 7) & 255) << 24 | ((x * 17 + y) & 255) << 16
                    | ((y * 19 + x) & 255) << 8 | ((x * 3 + y * 5) & 255));
        }
        return image;
    }
    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param image image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage image) { return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth()); }
    /** Checks the reference and rendered images for exact pixel equality.
     * @param a first reference input
     * @param b second comparison input
     */
    private static void same(BufferedImage a, BufferedImage b) {
        check(a.getWidth() == b.getWidth() && a.getHeight() == b.getHeight(), "image dimensions differ");
        check(Arrays.equals(pixels(a), pixels(b)), "pixel mismatch");
    }
    /** Requires the supplied invalid operation to throw IllegalArgumentException.
     * @param task operation expected to fail
     */
    private static void rejects(Runnable task) { try { task.run(); } catch (IllegalArgumentException expected) { return; } throw new AssertionError("invalid argument accepted"); }
    /** Fails the verification immediately when its condition is false.
     * @param condition assertion result
     * @param message diagnostic on failure
     */
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
