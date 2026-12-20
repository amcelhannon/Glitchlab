package org.glitchlab.app;

import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.FrameSource;
import org.glitchlab.api.recipe.RecipeJsonCodec;
import org.glitchlab.api.stack.*;

import org.glitchlab.api.*;
import org.glitchlab.api.generation.*;
import java.util.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.glitchlab.effects.RGBSplitEffect;
import org.glitchlab.effects.BitDepthReductionEffect;

/** Independently compare typed API trajectories with the application codec. */
public final class GeneratedExperimentCheck {
    /** Prevents instantiation of the regression suite.
     */
    private GeneratedExperimentCheck() { }
    /** Checks generation, temporal evaluation and recipe reuse.
     * @throws IOException if test media cannot be read or written
     */
    public static void run() throws IOException {
        int checked = 0;
        for (var kind : ReviewCheck.ordinaryPolicies()) {
            for (var policy : SamplingPolicy.values()) {
                for (var interpolation : InterpolationMode.values()) {
                    check(kind, policy, interpolation);
                    checked++;
                }
            }
        }
        verifyExportAndRecipeReuse();
        verifyCurrentBitDepthRules();
        System.out.println("GeneratedExperimentCheck passed: " + checked + " typed profile/policy/interpolation combinations");
    }
    /** Compares generated trajectories for an ordinary effect.
     * @param parameterPolicy authoritative policy
     * @param policy sampling policy
     * @param interpolation interval mode
     * @param <P> concrete parameter type
     */
    private static <P> void check(EffectParameterPolicy<P> parameterPolicy, SamplingPolicy policy, InterpolationMode interpolation) {
        var times = List.of(0.0, .5, 1.0);
        var options = new SamplingOptions(policy);
        var original = parameterPolicy.createParameterTrajectory(4172L, options, times, interpolation);
        var activation = new ActivationCurve(List.of(new Keyframe<Double>(0, 0.0, InterpolationMode.SMOOTH),
                new Keyframe<Double>(.5, 1.0, InterpolationMode.HOLD), new Keyframe<Double>(1, 0.0, InterpolationMode.HOLD)));
        var decodedKeyframes = new ArrayList<Keyframe<P>>();
        for (var keyframe : original.keyframes()) {
            P decoded = ReviewCheck.readManualParameters(parameterPolicy, ReviewCheck.formatScalarRecord(keyframe.value()));
            if (!decoded.equals(keyframe.value())) throw new AssertionError("Keyframe roundtrip: " + parameterPolicy.getName());
            var context = new EffectContext(718, .5);
            var manual = EffectStepFactory.createEffectStepFromExplicitParameters(parameterPolicy, decoded,
                    1, context, EffectRegion.FULL_IMAGE);
            if (!manual.parameters().equals(decoded) || !manual.context().equals(context)) {
                throw new AssertionError("Manual decoder differs: " + parameterPolicy.getName());
            }
            decodedKeyframes.add(new Keyframe<>(keyframe.seconds(), decoded, keyframe.transitionModeToNext()));
        }
        var track = new EffectStackEntry<>(718L, 0, parameterPolicy.createParameterTrajectory(decodedKeyframes),
                EffectRegion.FULL_IMAGE, 0, activation);
        for (double time : List.of(0.0, .25, .5, .75, 1.0)) {
            var expected = new EffectStep<>(parameterPolicy.getDefinition().getOrdinaryRenderer(), parameterPolicy.calculateActivatedParameters(original.evaluateParametersAtTime(time), activation.evaluateActivationStrengthAtTime(time)), new EffectContext(718L, time), EffectRegion.FULL_IMAGE);
            var resolved = EffectStepFactory.createEffectStepAtTime(track, time);
            if (activation.evaluateActivationStrengthAtTime(time) == 0) {
                if (resolved.isPresent()) throw new AssertionError("Inactive entry executed");
                continue;
            }
            var actual = resolved.orElseThrow();
            if (!expected.parameters().equals(actual.parameters()) || !expected.context().equals(actual.context()))
                throw new AssertionError("Trajectory roundtrip: " + parameterPolicy.getName());
        }
    }

    /** Saved parameter values, not resampling, determine recipe output.
     * @throws IOException if test media cannot be read or written
     */
    private static void verifyExportAndRecipeReuse() throws IOException {
        Path root = Files.createTempDirectory("glitch-generated-check-");
        try {
            var source = new BufferedImage(40, 29, BufferedImage.TYPE_INT_ARGB);
            var random = new Random(74);
            for (int y = 0; y < source.getHeight(); y++) {
                for (int x = 0; x < source.getWidth(); x++) source.setRGB(x, y, random.nextInt());
            }
            Path input = root.resolve("source.png");
            RecipeExporter.writeImage(source, input);
            // Deliberately different from the exact preferred sampler's 0.02 shift.
            var region = new EffectRegion(.1, .2, .8, .9);
            var parameters = new RGBSplitEffect.Parameters(.05, 90);
            var trajectory = EffectParameterPolicies.RGB_SPLIT.createParameterTrajectory(List.of(
                    new Keyframe<>(0, parameters, InterpolationMode.LINEAR),
                    new Keyframe<>(1, parameters, InterpolationMode.HOLD)));
            var activation = new ActivationCurve(List.of(new Keyframe<>(0, 0.0, InterpolationMode.LINEAR),
                    new Keyframe<>(.5, 1.0, InterpolationMode.HOLD), new Keyframe<>(1, 0.0, InterpolationMode.HOLD)));
            var entry = new EffectStackEntry<>(718, 0, trajectory, region, 0, activation);
            var recipe = new Recipe("source", new EffectStack(List.of(entry)), 1, List.of());
            Path output = EffectComparisonGenerator.exportResolvedVariants(List.of(
                    new EffectComparisonGenerator.Variant("Saved targets", recipe)), FrameSource.fromStillImage(source), 2,
                    true, root.resolve("exports"));
            Path variant = output.resolve("variant-1");
            BufferedImage middle = ImageIO.read(variant.resolve("frame-000001.png").toFile());
            BufferedImage expected = new EffectStep<>(new RGBSplitEffect(), new RGBSplitEffect.Parameters(.05, 90),
                    new EffectContext(718, .5), region).apply(source);
            assertPixels(expected, middle, "saved targets used for actual render");
            assertPixels(source, ImageIO.read(variant.resolve("frame-000000.png").toFile()), "zero onset");
            assertPixels(source, ImageIO.read(variant.resolve("frame-000002.png").toFile()), "zero recovery");
            var saved = RecipeJsonCodec.decodeRecipe(Files.readString(variant.resolve("recipe.json")));
            Path repeated = RecipeExporter.exportRecipe(saved, Map.of("source", FrameSource.fromStillImage(source)),
                    2, true, root.resolve("repeated"));
            for (int frame = 0; frame < 3; frame++) {
                String filename = "frame-%06d.png".formatted(frame);
                if (Files.mismatch(variant.resolve(filename), repeated.resolve(filename)) != -1) {
                    throw new AssertionError("Generated comparison differs from normal recipe playback");
                }
            }
            if (Files.exists(output.resolve("parameters.csv")) || Files.exists(output.resolve("experiment.properties"))) {
                throw new AssertionError("Obsolete comparison reporting was written");
            }
            for (String relative : List.of("comparison.png", "original.png",
                    "variant-1/comparison.png", "variant-1/preview.gif")) {
                if (!Files.isRegularFile(output.resolve(relative))) throw new AssertionError("Missing export: " + relative);
            }
            Path savedRecipe = variant.resolve("recipe.json");
            String originalJson = Files.readString(savedRecipe);
            String invalidJson = originalJson.replace("\"shiftFraction\" : 0.05", "\"shiftFraction\" : 1.01");
            if (invalidJson.equals(originalJson)) throw new AssertionError("Test must modify the saved parameter");
            Files.writeString(savedRecipe, invalidJson);
            Path rejected = root.resolve("rejected");
            try {
                RecipeJsonCodec.decodeRecipe(Files.readString(savedRecipe));
                throw new AssertionError("Invalid technical target accepted");
            } catch (IllegalArgumentException expectedRejection) {
                if (Files.exists(rejected)) throw new AssertionError("Rejected export created files");
            }
        } finally {
            try (var files = Files.walk(root)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }

    /** Resolved keyframes obey technical limits regardless of their recorded sampling provenance. */
    private static void verifyCurrentBitDepthRules() {
        var policy = EffectParameterPolicies.BIT_DEPTH_REDUCTION;
        for (var mode : BitDepthReductionEffect.Mode.values()) {
            for (boolean dither : new boolean[]{false, true}) {
                String target = "5," + mode + "," + dither;
                var parameters = new BitDepthReductionEffect.Parameters(5, mode, dither);
                var manual = ReviewCheck.readManualParameters(EffectParameterPolicies.BIT_DEPTH_REDUCTION, target);
                if (!manual.equals(parameters)) throw new AssertionError("Manual five-bit settings rejected");
                var trajectory = policy.createParameterTrajectory(List.of(new Keyframe<>(0, parameters, InterpolationMode.SMOOTH),
                        new Keyframe<>(1, parameters, InterpolationMode.HOLD)));
                var entry = new EffectStackEntry<>(718, 0, trajectory, EffectRegion.FULL_IMAGE);
                var recipe = new Recipe("source", new EffectStack(List.of(entry)), 1, List.of());
                var track = RecipeJsonCodec.decodeRecipe(RecipeJsonCodec.encodeRecipe(recipe)).stack().entries().getFirst();
                if (!EffectStepFactory.createEffectStepAtTime(track, 1).orElseThrow().parameters().equals(manual))
                    throw new AssertionError("Resolved five-bit keyframe rejected or changed");
            }
        }
        var parameters = new BitDepthReductionEffect.Parameters(3, BitDepthReductionEffect.Mode.RGB, false);
        for (double invalidTime : new double[]{0, -1, Double.NaN, Double.POSITIVE_INFINITY}) {
            try {
                policy.createParameterTrajectory(List.of(new Keyframe<>(0, parameters, InterpolationMode.SMOOTH),
                        new Keyframe<>(invalidTime, parameters, InterpolationMode.HOLD)));
                throw new AssertionError("Invalid target times accepted: " + invalidTime);
            } catch (IllegalArgumentException expected) { /* invalid time */ }
        }
        System.out.println("Current manual and generated bit-depth rules passed");
    }

    /** Requires exact ARGB equality.
     * @param expected reference image
     * @param actual rendered image
     * @param label assertion context
     */
    private static void assertPixels(BufferedImage expected, BufferedImage actual, String label) {
        int width = expected.getWidth(), height = expected.getHeight();
        if (actual.getWidth() != width || actual.getHeight() != height || !Arrays.equals(
                expected.getRGB(0, 0, width, height, null, 0, width),
                actual.getRGB(0, 0, width, height, null, 0, width))) {
            throw new AssertionError(label);
        }
    }
}
