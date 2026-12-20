package org.glitchlab.app;

import org.glitchlab.api.*;
import org.glitchlab.api.generation.*;
import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.RecipeJsonCodec;
import org.glitchlab.api.stack.*;
import org.glitchlab.effects.*;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;

/** Checks the typed trajectory contract independently of artistic guidance. */
public final class UnifiedTrajectoryCheck {
    /** Number of successful assertions. */
    private static int checks;
    /** Prevents instantiation of the regression suite.
     */
    private UnifiedTrajectoryCheck() { }

    /** Runs typed trajectory, scheduling, validation and intrinsic-motion regressions.
     */
    public static void run() {
        checkConstantAndAnimatedStack();
        checkCircularDirections();
        checkExtremeFrequencies();
        checkValidation();
        checkIntrinsicMotion();
        checkScheduledActivation();
        System.out.println("UnifiedTrajectoryCheck: " + checks + " assertions passed.");
    }

    /** Verifies immutable stack construction, parameter evaluation and JSON round trips.
     */
    private static void checkConstantAndAnimatedStack() {
        var effect = EffectParameterPolicies.RGB_SPLIT;
        var constant = new RGBSplitEffect.Parameters(.4, 350); // technically legal, not artistic
        var region = new EffectRegion(.1, .2, .9, .8);
        var empty = new EffectStack();
        var stack = empty.addConfiguredEffect(new EffectStackEntry<>(17, 0, effect.createConstantTrajectory(constant), region));
        check(empty.entries().isEmpty());
        var first = stack.entries().getFirst();
        check(first.trajectory().keyframes().size() == 1);
        check(first.trajectory().keyframes().getFirst().seconds() == 0);
        check(!effect.isWithinArtisticRanges(constant));
        for (double time : new double[]{0, .1, 3, 100}) {
            var step = EffectStepFactory.createEffectStepsAtTime(stack, time).getFirst();
            check(step.parameters() == constant);
            check(step.context().equals(new EffectContext(17, time)));
            check(step.region().equals(region));
        }
        var end = new RGBSplitEffect.Parameters(.8, 10);
        var middle = new RGBSplitEffect.Parameters(.6, 0);
        var trajectory = effect.createParameterTrajectory(List.of(new Keyframe<>(0, constant, InterpolationMode.LINEAR),
                new Keyframe<>(2, middle, InterpolationMode.HOLD), new Keyframe<>(5, end, InterpolationMode.LINEAR)));
        var both = stack.addConfiguredEffect(new EffectStackEntry<>(18, 0, trajectory, region));
        check(stack.entries().size() == 1 && both.entries().size() == 2);
        check(EffectStepFactory.createEffectStepsAtTime(both, 2).get(1).parameters() == middle);
        check(EffectStepFactory.createEffectStepsAtTime(both, 5).get(1).parameters() == end);
        check(EffectStepFactory.createPreviewEffectSteps(both, 7, .4).get(1).parameters() == middle);
        check(EffectStepFactory.createPreviewEffectSteps(both, 7, .4).get(1).context().elapsedTimeSeconds() == 7);
        var encoded = RecipeJsonCodec.encodeRecipe(new Recipe("source", both, 5, List.of()));
        check(encoded.contains("\"HOLD\""));
        var decoded = RecipeJsonCodec.decodeRecipe(encoded).stack();
        check(decoded.equals(both));
        check(decoded.entries().get(1).trajectory().keyframes().get(1).transitionModeToNext() == InterpolationMode.HOLD);
        check(decoded.entries().get(1).trajectory().evaluateParametersAtTime(4).equals(middle));
        check(decoded.hashCode() == both.hashCode());
        check(RecipeJsonCodec.encodeRecipe(new Recipe("source", decoded, 5, List.of())).equals(encoded));
        check(EffectStepFactory.createEffectStepsAtTime(decoded, 3).equals(EffectStepFactory.createEffectStepsAtTime(both, 3)));
        var manuallyParsed = ReviewCheck.createManualEntry(EffectParameterPolicies.RGB_SPLIT, 18, 0,
                List.of("0.4", "350"), List.of("0.8", "10"), region);
        var typed = effect.createParameterTrajectory(List.of(new Keyframe<>(0, constant, InterpolationMode.LINEAR),
                new Keyframe<>(1, end, InterpolationMode.LINEAR)));
        for (int i = 0; i <= 100; i++) {
            double progress = i / 100.0;
            check(EffectStepFactory.createPreviewEffectStep(manuallyParsed, 7, progress).orElseThrow().parameters().equals(typed.evaluateParametersAtTime(progress)));
        }
        var auto = effect.createParameterTrajectory(123, List.of(0.0, 2.0));
        var sampled = new EffectStack().addConfiguredEffect(new EffectStackEntry<>(17, 0, auto, region));
        check(sampled.entries().getFirst().trajectory() == auto);
        check(new EffectStack().addConstantEffect(effect, constant).entries().size() == 1);
        check(new EffectStack().addAnimatedEffect(auto).entries().size() == 1);
    }

    /** Checks angular interpolation at exact keyframes and across the wrap boundary.
     */
    private static void checkCircularDirections() {
        for (double[] example : new double[][]{{350, 10, 0}, {10, 350, 0}, {0, 180, 90},
                {180, 0, 90}, {360, 360, 360}, {360, 0, 0}}) {
            var a = new RGBSplitEffect.Parameters(.1, example[0]);
            var b = new RGBSplitEffect.Parameters(.9, example[1]);
            for (var mode : InterpolationMode.values()) {
                var curve = EffectParameterPolicies.RGB_SPLIT.createParameterTrajectory(List.of(new Keyframe<>(0, a, mode),
                        new Keyframe<>(1, b, mode)));
                check(curve.evaluateParametersAtTime(0) == a && curve.evaluateParametersAtTime(1) == b);
                check(curve.evaluateParametersAtTime(.5).directionDegrees() == (mode == InterpolationMode.HOLD ? example[0] : example[2]));
            }
        }
    }

    /** Verifies finite interpolation between extreme opposite frequencies.
     */
    private static void checkExtremeFrequencies() {
        var a = new VHSRollEffect.Parameters(.1, .2, -Double.MAX_VALUE, VHSRollEffect.EdgeShape.SHARP);
        var b = new VHSRollEffect.Parameters(.5, .6, Double.MAX_VALUE, VHSRollEffect.EdgeShape.TAPERED);
        var trajectory = EffectParameterPolicies.VHS_ROLL.createParameterTrajectory(List.of(new Keyframe<>(0, a, InterpolationMode.LINEAR),
                new Keyframe<>(1, b, InterpolationMode.LINEAR)));
        check(trajectory.evaluateParametersAtTime(.5).rollCyclesPerSecond() == 0);
        for (int i = 0; i <= 100; i++) check(Double.isFinite(trajectory.evaluateParametersAtTime(i / 100.0).rollCyclesPerSecond()));
    }

    /** Rejects invalid times, offsets, preview progress and schema versions.
     */
    private static void checkValidation() {
        var empty = new EffectStack();
        for (double invalid : new double[]{-1, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            rejects(() -> EffectStepFactory.createEffectStepsAtTime(empty, invalid));
            rejects(() -> EffectStepFactory.createPreviewEffectSteps(empty, invalid, .5));
            rejects(() -> EffectStepFactory.createPreviewEffectSteps(empty, 0, invalid));
        }
        rejects(() -> EffectStepFactory.createPreviewEffectSteps(empty, 0, 1.01));
        var trajectory = EffectParameterPolicies.RGB_SPLIT.createConstantTrajectory(new RGBSplitEffect.Parameters(.2, 0));
        rejects(() -> new EffectStackEntry<>(1, -1, trajectory, EffectRegion.FULL_IMAGE));
        var overflow = new EffectStackEntry<>(1, Double.MAX_VALUE, trajectory, EffectRegion.FULL_IMAGE);
        rejects(() -> EffectStepFactory.createEffectStepAtTime(overflow, Double.MAX_VALUE));
        var encoded = RecipeJsonCodec.encodeRecipe(new Recipe("source", new EffectStack().addConfiguredEffect(new EffectStackEntry<>(1, 0, EffectParameterPolicies.RGB_SPLIT.createConstantTrajectory(
                new RGBSplitEffect.Parameters(.2, 0)), EffectRegion.FULL_IMAGE))));
        rejects(() -> RecipeJsonCodec.decodeRecipe(encoded.replace("\"schemaVersion\" : 2", "\"schemaVersion\" : 3")));
    }

    /** Distinguishes constant parameter values from elapsed renderer motion.
     */
    private static void checkIntrinsicMotion() {
        var source = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            source.setRGB(x, y, 0xff000000 | ((x * 17) << 16) | ((y * 17) << 8));
        }
        var p = new VHSRollEffect.Parameters(.25, .25, .5, VHSRollEffect.EdgeShape.SHARP);
        var stack = new EffectStack().addConfiguredEffect(new EffectStackEntry<>(42, 0, EffectParameterPolicies.VHS_ROLL.createConstantTrajectory(p), EffectRegion.FULL_IMAGE));
        var steps0 = EffectStepFactory.createEffectStepsAtTime(stack, 0);
        var steps1 = EffectStepFactory.createEffectStepsAtTime(stack, .5);
        check(steps0.getFirst().parameters() == steps1.getFirst().parameters());

        var first = EffectPipeline.apply(source, steps0);
        var second = EffectPipeline.apply(source, steps1);
        check(!Arrays.equals(readARGBPixels(first), readARGBPixels(second)));
        check(Arrays.equals(readARGBPixels(second), readARGBPixels(new VHSRollEffect().apply(source, p, new EffectContext(42, .5)))));
    }

    /** Checks the public stack's scheduling, clocks, native activation and JSON round-trip contract. */
    private static void checkScheduledActivation() {
        var policy = EffectParameterPolicies.RGB_SPLIT;
        var first = new RGBSplitEffect.Parameters(.2, 0);
        var last = new RGBSplitEffect.Parameters(.6, 0);
        var trajectory = policy.createParameterTrajectory(List.of(new Keyframe<>(0, first, InterpolationMode.LINEAR),
                new Keyframe<>(4, last, InterpolationMode.HOLD)));
        var activation = new ActivationCurve(List.of(new Keyframe<>(0, 0.0, InterpolationMode.LINEAR),
                new Keyframe<>(2, 1.0, InterpolationMode.HOLD), new Keyframe<>(3, 0.0, InterpolationMode.HOLD),
                new Keyframe<>(4, 1.0, InterpolationMode.HOLD)));
        var region = new EffectRegion(.1, .2, .8, .9);
        var entry = new EffectStackEntry<>(37, .25, trajectory, region, 5, activation);
        var stack = new EffectStack().addConfiguredEffect(entry);
        check(EffectStepFactory.createEffectStepsAtTime(stack, Math.nextDown(5.0)).isEmpty());
        check(EffectStepFactory.createEffectStepsAtTime(stack, 5).isEmpty());
        check(EffectStepFactory.createPreviewEffectSteps(stack, 5, 1).isEmpty());
        var step = EffectStepFactory.createEffectStepAtTime(entry, 6).orElseThrow();
        check(step.parameters().equals(policy.calculateActivatedParameters(trajectory.evaluateParametersAtTime(1), .5)));
        check(step.context().equals(new EffectContext(37, 1.25)));
        check(step.region().equals(region));
        var preview = EffectStepFactory.createPreviewEffectStep(entry, 6, 1).orElseThrow();
        check(preview.parameters().equals(policy.calculateActivatedParameters(last, .5)));
        check(preview.context().equals(step.context()));
        check(EffectStepFactory.createEffectStepsAtTime(stack, 8).isEmpty());
        check(EffectStepFactory.createEffectStepAtTime(entry, 9).orElseThrow().context().equals(new EffectContext(37, 4.25)));
        check(EffectStepFactory.createEffectStepAtTime(entry, 20).orElseThrow().parameters().equals(last));
        check(EffectStepFactory.createEffectStepAtTime(entry, 6).orElseThrow().equals(step));
        var second = new EffectStackEntry<>(38, 0, policy.createConstantTrajectory(first), EffectRegion.FULL_IMAGE);
        var ordered = stack.addConfiguredEffect(second);
        check(EffectStepFactory.createEffectStepsAtTime(ordered, 5).getFirst().context().seed() == 38);
        check(EffectStepFactory.createEffectStepsAtTime(ordered, 6).stream().map(x -> x.context().seed()).toList().equals(List.of(37L, 38L)));
        check(ordered.entries().getFirst() == entry && stack.entries().size() == 1);
        var restored = RecipeJsonCodec.decodeRecipe(RecipeJsonCodec.encodeRecipe(new Recipe("source", ordered, 20, List.of()))).stack();
        check(restored.equals(ordered));
        check(restored.hashCode() == ordered.hashCode());
        for (double t : new double[]{0, 5, 6, 7, 8, 9, 20}) {
            check(EffectStepFactory.createEffectStepsAtTime(restored, t).equals(EffectStepFactory.createEffectStepsAtTime(ordered, t)));
        }
        var input = new BufferedImage(3, 3, BufferedImage.TYPE_INT_ARGB);
        input.setRGB(1, 1, 0x11ff1234);
        var result = EffectPipeline.apply(input, EffectStepFactory.createEffectStepsAtTime(stack, 8));
        check(result != input && Arrays.equals(readARGBPixels(input), readARGBPixels(result)));
        for (double invalid : new double[]{-1, Double.NaN, Double.POSITIVE_INFINITY}) {
            rejects(() -> new EffectStackEntry<>(37, 0, trajectory, region, invalid, activation));
        }
        var invalid = RecipeJsonCodec.encodeRecipe(new Recipe("source", stack, 20, List.of()))
                .replace("\"activationKeyframes\"", "\"invalidActivationKeyframes\"");
        rejects(() -> RecipeJsonCodec.decodeRecipe(invalid));
    }

    /** Reads packed ARGB pixels in row-major order.
     * @param image image to inspect
     * @return packed pixel values
     */
    private static int[] readARGBPixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    /** Requires invalid input to be rejected.
     * @param action invalid operation
     */
    private static void rejects(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException expected) { checks++; return; }
        throw new AssertionError("Expected rejection");
    }

    /** Counts a successful assertion or fails the suite.
     * @param condition expected invariant
     */
    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Unified trajectory assertion " + checks);
        checks++;
    }
}
