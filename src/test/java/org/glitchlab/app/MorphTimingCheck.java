package org.glitchlab.app;

import org.glitchlab.api.generation.EffectParameterPolicy;

import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.FrameSource;
import java.util.Map;
import org.glitchlab.api.recipe.RecipeJsonCodec;
import org.glitchlab.api.stack.*;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.EffectPipeline;
import org.glitchlab.api.EffectStep;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.generation.SamplingPolicy;
import org.glitchlab.api.generation.SamplingOptions;
import org.glitchlab.api.generation.InterpolationMode;
import org.glitchlab.api.generation.Keyframe;
import org.glitchlab.api.generation.EffectParameterPolicies;
import org.glitchlab.api.generation.ActivationCurve;
import org.glitchlab.api.morph.VoronoiMorph;
import org.glitchlab.api.morph.VoronoiMorphParameters;
import org.glitchlab.api.morph.VoronoiMorphEffect;
import org.glitchlab.effects.ChromaticSmearEffect;

import org.glitchlab.effects.PixelSortEffect;


import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Scanner;

/** Checks phase boundaries, native activation, untimed behavior and actual timed exports. */
public final class MorphTimingCheck {
    /** Prevents instantiation of the regression suite.
     */
    private MorphTimingCheck() { }

    /** Checks morph activation presets, effect policies and exported frames.
     * @throws IOException if test media cannot be read or written
     */
    public static void run() throws IOException {
        verifyPresets();
        verifyGuidedActivationSelection();
        verifyAllProfiles();
        Path root = Files.createTempDirectory("glitch-morph-timing-");
        try {
            verifyExports(root);
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Morph timing: phase boundaries, 15 native profiles, manual native activation, clean endpoints and recipe reuse passed");
    }

    /** Verifies timing and strengths of activation presets.
     * @throws IOException if a checked media operation fails
     */
    private static void verifyPresets() throws IOException {
        double[] times = {0, .2, 1, 2, 2.5, 3, 3.5, 4};
        double[][] expected = {
                {1, 1, 1, 1, 1, 1, 1, 1},
                {0, .5, 1, 0, 0, 1, 1, 0},
                {0, 0, 0, 1, 0, 0, 0, 0},
                {0, 0, 0, 0, 0, 1, 1, 0}
        };
        for (var preset : MorphActivationPresets.Preset.values()) {
            var curve = MorphActivationPresets.createActivationCurve(preset, 2, .5, 1.5);
            for (int i = 0; i < times.length; i++) {
                require(Math.abs(curve.evaluateActivationStrengthAtTime(times[i]) - expected[preset.ordinal()][i]) < 1e-12, "Preset " + preset);
            }
            require(roundTripStack(new EffectStack(List.of(withActivation(setting(EffectParameterPolicies.RGB_SPLIT, "0.05,90", 718), curve)))).entries().getFirst().activation().keyframes().equals(curve.keyframes()), "Curve round trip");
        }
        var noHold = MorphActivationPresets.createActivationCurve(MorphActivationPresets.Preset.MOVEMENT, 2, 0, 1);
        require(noHold.evaluateActivationStrengthAtTime(2) == 0 && noHold.evaluateActivationStrengthAtTime(2.5) == 1 && noHold.evaluateActivationStrengthAtTime(3) == 0, "Zero hold boundaries");
        require(noHold.keyframes().equals(List.of(new Keyframe<>(0, 0.0, InterpolationMode.SMOOTH), new Keyframe<>(.4, 1.0, InterpolationMode.HOLD),
                new Keyframe<>(1.6, 1.0, InterpolationMode.SMOOTH), new Keyframe<>(2, 0.0, InterpolationMode.SMOOTH),
                new Keyframe<>(2.2, 1.0, InterpolationMode.HOLD), new Keyframe<>(2.8, 1.0, InterpolationMode.SMOOTH),
                new Keyframe<>(3, 0.0, InterpolationMode.HOLD))),
                "Adjacent movement keyframes preserve the shared boundary and outgoing ramp");
        var forwardOnly = MorphActivationPresets.createActivationCurve(MorphActivationPresets.Preset.MOVEMENT, 2, 0, 0);
        require(forwardOnly.evaluateActivationStrengthAtTime(0) == 0 && forwardOnly.evaluateActivationStrengthAtTime(1) == 1 && forwardOnly.evaluateActivationStrengthAtTime(2) == 0, "Forward only");
        require(MorphActivationPresets.createActivationCurve(MorphActivationPresets.Preset.TARGET, 2, 0, 0).evaluateActivationStrengthAtTime(2) == 1, "Forward-only target");
        rejects(() -> MorphActivationPresets.createActivationCurve(MorphActivationPresets.Preset.TARGET, 2, 0, 1));
        rejects(() -> MorphActivationPresets.createActivationCurve(MorphActivationPresets.Preset.RETURN, 2, 0, 0));
    }

    /**
     * Exercises shared and independent presets through the real guided builder.
     * A shared immutable curve should be retained, not regenerated per effect.
     * Individual and custom timing must remain available, and unavailable presets
     * must retry without changing the selected effect configurations or seeds.
     */
    private static void verifyGuidedActivationSelection() {
        String commonInputs = String.join("\n", "2", "y", ".5", "1.5", "n", "y", "2",
                "4", "1", "11", "4", "1", "12", "1") + "\n";
        Recipe sharedRecipe;
        try (var scanner = new Scanner(commonInputs + "2\n13\n")) {
            sharedRecipe = new GuidedRecipeBuilder(scanner).buildMorphRecipe();
        }
        var sharedEntries = sharedRecipe.stack().entries();
        require(sharedEntries.size() == 3, "Guided shared morph retains both effects");
        var movement = MorphActivationPresets.createActivationCurve(MorphActivationPresets.Preset.MOVEMENT, 2, .5, 1.5);
        require(sharedEntries.get(1).activation().equals(movement), "Shared movement preset values");
        require(sharedEntries.get(1).activation() == sharedEntries.get(2).activation(),
                "Both entries retain the same immutable shared curve");
        require(sharedEntries.get(1).seed() == 11 && sharedEntries.get(2).seed() == 12,
                "Shared timing preserves renderer seeds");

        try (var scanner = new Scanner(commonInputs + "5\n3\n4\n13\n")) {
            var entries = new GuidedRecipeBuilder(scanner).buildMorphRecipe().stack().entries();
            require(entries.get(1).activation().equals(MorphActivationPresets.createActivationCurve(
                    MorphActivationPresets.Preset.TARGET, 2, .5, 1.5)), "Individual target-only preset");
            require(entries.get(2).activation().equals(MorphActivationPresets.createActivationCurve(
                    MorphActivationPresets.Preset.RETURN, 2, .5, 1.5)), "Individual return-only preset");
        }
        // Select individual custom timing for the first effect and full activation for the second.
        try (var scanner = new Scanner(commonInputs + "5\n5\n2\n0\n0\n1\n4\n100\n3\n1\n13\n")) {
            var entries = new GuidedRecipeBuilder(scanner).buildMorphRecipe().stack().entries();
            require(entries.get(1).activation().keyframes().equals(List.of(
                    new Keyframe<>(0, 0.0, InterpolationMode.LINEAR),
                    new Keyframe<>(4, 1.0, InterpolationMode.HOLD))), "Individual custom activation keyframes");
            require(entries.get(2).activation() == ActivationCurve.FULL_ACTIVATION, "Individual full activation");
        }
        // Forward-only playback cannot select RETURN; the next answer selects THROUGHOUT.
        String forwardOnlyInputs = String.join("\n", "2", "n", "n", "y", "1", "4", "1", "11",
                "4", "1", "13") + "\n";
        try (var scanner = new Scanner(forwardOnlyInputs)) {
            var entries = new GuidedRecipeBuilder(scanner).buildMorphRecipe().stack().entries();
            require(entries.get(1).activation() == ActivationCurve.FULL_ACTIVATION,
                    "Unavailable return-only preset retries correctly");
            require(entries.get(1).seed() == 11, "Preset retry preserves renderer seed");
        }
    }

    /** Checks activation and region preservation for every ordinary effect.
     * @throws IOException if a checked media operation fails
     */
    private static void verifyAllProfiles() throws IOException {
        var curve = new ActivationCurve(List.of(new Keyframe<>(0, 0.0, InterpolationMode.LINEAR), new Keyframe<>(1, 1.0, InterpolationMode.HOLD)));
        for (var kind : ReviewCheck.ordinaryPolicies()) {
            String target = ReviewCheck.formatScalarRecord(kind.sampleParameters(42, SamplingPolicy.EXACT_PREFERRED));
            var setting = setting(kind, target, 718);
            var tracks = roundTripStack(new EffectStack(List.of(withActivation(setting, curve))));
            require(EffectStepFactory.createEffectStepsAtTime(tracks, 0).isEmpty(), "Zero activation " + kind);
            var reference = withActivation(setting, curve);
            for (double time : new double[]{.25, .5, 1}) {
                require(EffectStepFactory.createEffectStepsAtTime(tracks, time).getFirst().parameters().equals(EffectStepFactory.createEffectStepAtTime(reference, time).orElseThrow().parameters()), "Native activation " + kind);
                require(EffectStepFactory.createEffectStepsAtTime(tracks, time).getFirst().region().equals(setting.region()), "Native region " + kind);
            }
        }
        var custom = setting(EffectParameterPolicies.BIT_DEPTH_REDUCTION, "7,RGB,false", 1);
        var experiment = new EffectStack(List.of(withActivation(custom, curve)));
        var tracks = roundTripStack(experiment);
        require(EffectStepFactory.createEffectStepsAtTime(tracks, 0).isEmpty(), "Custom off");
        var expected = new org.glitchlab.effects.BitDepthReductionEffect.Parameters(8,
                org.glitchlab.effects.BitDepthReductionEffect.Mode.RGB, false);
        require(EffectStepFactory.createEffectStepsAtTime(tracks, .25).getFirst().parameters().equals(expected), "Custom native activation");
        require(EffectStepFactory.createEffectStepsAtTime(tracks, .25).getFirst().region().equals(custom.region()), "Native region");
        String invalid = RecipeJsonCodec.encodeRecipe(new Recipe("source", experiment, 1, List.of()))
                .replace("\"activationKeyframes\"", "\"invalidActivationKeyframes\"");
        rejects(() -> RecipeJsonCodec.decodeRecipe(invalid));
    }

    /** Compares morph exports with direct rendering at matching times.
     * @param root temporary test directory
     * @throws IOException if test media cannot be read or written
     */
    private static void verifyExports(Path root) throws IOException {
        var source = new BufferedImage(24, 16, BufferedImage.TYPE_INT_ARGB);
        var target = new BufferedImage(24, 16, BufferedImage.TYPE_INT_ARGB);
        var random = new java.util.Random(89);
        for (int y = 0; y < source.getHeight(); y++) {
            for (int x = 0; x < source.getWidth(); x++) {
                source.setRGB(x, y, 0xff000000 | random.nextInt(1 << 24));
                target.setRGB(x, y, source.getRGB(x, y) ^ 0x00ffffff);
            }
        }
        Path a = root.resolve("a.png"), b = root.resolve("b.png");
        RecipeExporter.writeImage(source, a);
        RecipeExporter.writeImage(target, b);
        var smear = setting(EffectParameterPolicies.CHROMATIC_SMEAR, "0.08,0.85,RIGHT", 718);
        var sort = setting(EffectParameterPolicies.PIXEL_SORT, "HORIZONTAL,LUMA,ASCENDING,0.15,0.85,0.4,1.0,1", 719);
        var experiment = new EffectStack(List.of(smear, sort));
        var settings = new VoronoiMorphParameters(384,
                VoronoiMorphParameters.Fit.STRETCH, VoronoiMorphParameters.Strategy.HYBRID, 0, 0, 1, 1.5, .6);
        var configuration = new VoronoiMorphEffect.MorphConfiguration(settings, "target", 0, 0,
                VoronoiMorphEffect.ContentMode.FIXED_IMAGE);
        var policy = EffectParameterPolicies.VORONOI_MORPH;
        var trajectory = policy.createParameterTrajectory(List.of(
                new Keyframe<>(0, new VoronoiMorphEffect.Parameters(configuration, 0), InterpolationMode.LINEAR),
                new Keyframe<>(2, new VoronoiMorphEffect.Parameters(configuration, 1), InterpolationMode.HOLD),
                new Keyframe<>(2.5, new VoronoiMorphEffect.Parameters(configuration, 1), InterpolationMode.LINEAR),
                new Keyframe<>(4, new VoronoiMorphEffect.Parameters(configuration, 0), InterpolationMode.HOLD)));
        var morphEntry = new EffectStackEntry<>(4172, 0, trajectory, EffectRegion.FULL_IMAGE);
        var sources = Map.of("source", FrameSource.fromStillImage(source), "target", FrameSource.fromStillImage(target));
        var legacy = RecipeExporter.exportRecipe(new Recipe("source", new EffectStack(List.of(morphEntry, smear, sort)), 4, List.of()), sources, 4, true, root.resolve("untimed"));
        var throughout = MorphActivationPresets.createActivationCurve(MorphActivationPresets.Preset.THROUGHOUT, 2, .5, 1.5);
        var constant = RecipeExporter.exportRecipe(new Recipe("source", new EffectStack(List.of(morphEntry, withActivation(smear, throughout), withActivation(sort, throughout))), 4, List.of()), sources, 4, true, root.resolve("throughout"));
        for (int i = 0; i <= 16; i++) equal(frame(legacy, i), frame(constant, i), "Throughout matches untimed " + i);
        var movement = MorphActivationPresets.createActivationCurve(MorphActivationPresets.Preset.MOVEMENT, 2, .5, 1.5);
        var returning = MorphActivationPresets.createActivationCurve(MorphActivationPresets.Preset.RETURN, 2, .5, 1.5);
        var timed = RecipeExporter.exportRecipe(new Recipe("source", new EffectStack(List.of(morphEntry, withActivation(smear, movement), withActivation(sort, returning))), 4, List.of()), sources, 4, true, root.resolve("timed"));
        require(trajectory.evaluateParametersAtTime(1).progress() == .5, "Forward progress");
        require(trajectory.evaluateParametersAtTime(3).progress() == 1 - 0.5 / 1.5, "Reverse progress");
        var plan = VoronoiMorph.prepareMorphPlan(source, target, settings, 4172);
        rejects(() -> new VoronoiMorphEffect.Parameters(configuration, 1.5));
        rejects(() -> policy.createParameterTrajectory(List.of(
                new Keyframe<>(0, new VoronoiMorphEffect.Parameters(configuration, 0), InterpolationMode.HOLD),
                new Keyframe<>(0, new VoronoiMorphEffect.Parameters(configuration, 1), InterpolationMode.HOLD))));

        for (int i : new int[]{0, 8, 10, 16}) {
            double expectedProgress = i == 0 || i == 16 ? 0 : 1;
            equal(plan.renderAtProgress(expectedProgress), frame(timed, i), "Clean phase boundary " + i);
        }
        // At one second only smear is fully active; during return both are fully active in stack order.
        var smearStep = new EffectStep<>(new ChromaticSmearEffect(), new ChromaticSmearEffect.Parameters(.08, .85,
                ChromaticSmearEffect.Direction.RIGHT), new EffectContext(718, 1), smear.region());
        equal(EffectPipeline.apply(plan.renderAtProgress(.5), List.of(smearStep)), frame(timed, 4), "Forward order");
        var sortStep = new EffectStep<>(new PixelSortEffect(), new PixelSortEffect.Parameters(PixelSortEffect.Axis.HORIZONTAL,
                PixelSortEffect.Metric.LUMA, PixelSortEffect.Order.ASCENDING, .15, .85, .4, 1, 1), new EffectContext(719, 3), sort.region());
        var returningSmear = new EffectStep<>(new ChromaticSmearEffect(), smearStep.parameters(), new EffectContext(718, 3), smear.region());
        equal(EffectPipeline.apply(plan.renderAtProgress(1 - 0.5 / 1.5), List.of(returningSmear, sortStep)), frame(timed, 12), "Return order");
        equal(EffectPipeline.apply(plan.renderAtProgress(0), EffectStepFactory.createPreviewEffectSteps(experiment, 0, 0)), frame(legacy, 0), "Untimed still fully active");
        // Loading the saved recipe through its public codec yields identical normal playback.
        for (Path folder : List.of(legacy, timed)) {
            var restored = RecipeJsonCodec.decodeRecipe(Files.readString(folder.resolve("recipe.json")));
            var repeated = RecipeExporter.exportRecipe(restored, sources, 4, true, root.resolve(folder.getFileName() + "-repeated"));
            for (int index = 0; index <= 16; index++) equal(frame(folder, index), frame(repeated, index), "Reloaded morph " + index);
        }
        // A curve may extend beyond the output endpoint; the requested recipe is simply sampled within its duration.
        var extended = new ActivationCurve(List.of(new Keyframe<>(0, 0.0, InterpolationMode.HOLD), new Keyframe<>(5, 1.0, InterpolationMode.HOLD)));
        var extendedRecipe = new Recipe("source", new EffectStack(List.of(morphEntry, withActivation(smear, extended), sort)), 4, List.of());
        Path output = RecipeExporter.exportRecipe(extendedRecipe, sources, 4, false, root.resolve("extended-activation"));
        require(Files.exists(output.resolve("frame-000016.png")), "Valid extended activation was rejected");
    }

    /** Builds a constant occurrence using the live CLI decoder.
     * @param kind effect name
     * @param fields native parameter values
     * @param seed renderer seed
     * @return configured occurrence
     */
    private static EffectStackEntry<?> setting(EffectParameterPolicy<?> kind, String fields, long seed) {
        List<String> values = List.of(fields.split(","));
        return ReviewCheck.createManualEntry(kind, seed, 0, values, values, new EffectRegion(.1,.2,.9,.8));
    }

    /** Copies the occurrence while replacing its activation curve.
     * @param entry original typed occurrence
     * @param curve new activation curve
     * @param <P> parameter type
     * @return occurrence with the same parameters, timing, seed and region
     */
    private static <P> EffectStackEntry<P> withActivation(EffectStackEntry<P> entry, ActivationCurve curve) {
        return new EffectStackEntry<>(entry.seed(), entry.rendererTimeOffsetSeconds(), entry.trajectory(), entry.region(), entry.startTimeSeconds(), curve);
    }

    /** Verifies persistence through the same JSON codec used for application replay.
     * @param stack original stack
     * @return restored stack
     */
    private static EffectStack roundTripStack(EffectStack stack) {
        return RecipeJsonCodec.decodeRecipe(RecipeJsonCodec.encodeRecipe(new Recipe("source", stack, 4, List.of()))).stack();
    }

    /** Reads an exported frame.
     * @param folder export directory
     * @param i zero-based frame index
     * @return decoded image
     * @throws IOException if the image cannot be read
     */
    private static BufferedImage frame(Path folder, int i) throws IOException {
        return ImageIO.read(folder.resolve(String.format(java.util.Locale.ROOT, "frame-%06d.png", i)).toFile());
    }

    /** Requires exact pixel equality.
     * @param expected reference image
     * @param actual rendered image
     * @param message assertion context
     */
    private static void equal(BufferedImage expected, BufferedImage actual, String message) {
        int w = expected.getWidth(), h = expected.getHeight();
        require(w == actual.getWidth() && h == actual.getHeight(), message + " dimensions");
        require(Arrays.equals(expected.getRGB(0, 0, w, h, null, 0, w), actual.getRGB(0, 0, w, h, null, 0, w)), message);
    }

    /** Fails when an invariant is false.
     * @param condition expected invariant
     * @param message assertion context
     */
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    /** Checked operation used in rejection tests. */
    @FunctionalInterface private interface Work {
        /** Executes the operation under test.
         * @throws IOException if media access fails
         */
        void run() throws IOException;
    }

    /** Requires invalid input to be rejected.
     * @param work operation under test
     * @throws IOException if an unexpected I/O failure occurs
     */
    private static void rejects(Work work) throws IOException {
        try { work.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Expected invalid timing rejection");
    }
}
