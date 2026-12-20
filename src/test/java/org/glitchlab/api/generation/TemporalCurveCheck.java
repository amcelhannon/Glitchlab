package org.glitchlab.api.generation;

import java.util.ArrayList;
import java.util.List;
import org.glitchlab.effects.RGBSplitEffect;
import org.glitchlab.api.morph.VoronoiMorphEffect;
import org.glitchlab.api.morph.VoronoiMorphParameters;

/** Independent scalar interpolation, interval selection and boundary checks. */
public final class TemporalCurveCheck {
    /** Number of successful assertions recorded during this verification. */
    private static int assertions;

    /** Prevents construction of this static verification utility.
     */
    private TemporalCurveCheck() { }

    /** Checks reference interpolation, normalized activation and typed trajectories at exact and neighboring times.
     */
    public static void run() {
        assertions = 0;
        // Use the expanded cubic as an independent reference rather than the production factorization.
        for (var mode : InterpolationMode.values()) {
            for (int i = 0; i <= 1000; i++) {
                double t = i / 1000.0;
                double expected = referenceProgress(mode, t);
                near(mode.calculateInterpolationProgress(t), expected);
            }
        }
        checkSharedKeyframe();
        checkActivation();
        checkActivationFactories();
        checkTrajectory();
        checkMixedIntervals();
        checkMorphPlaybackEquivalence();
        System.out.println("TemporalCurveCheck: " + assertions + " assertions passed");
    }

    /** Evaluates the specified transition independently at normalized progress.
     * @param mode transition or rendering mode under test
     * @param t normalized progress or renderer context
     * @return reference interpolation fraction
     */
    private static double referenceProgress(InterpolationMode mode, double t) {
        return switch (mode) {
            case LINEAR -> t;
            case SMOOTH -> 3 * Math.pow(t, 2) - 2 * Math.pow(t, 3);
            case HOLD -> 0;
        };
    }

    /** Shared targets have no activation-specific restrictions; consuming curves validate their domains. */
    private static void checkSharedKeyframe() {
        var target = new Keyframe<>(0, "value", InterpolationMode.HOLD);
        check(target.value().equals("value"));
        check(target.transitionModeToNext() == InterpolationMode.HOLD);
        expect(NullPointerException.class, () -> new Keyframe<String>(0, null, InterpolationMode.HOLD));
        expect(IllegalArgumentException.class, () -> new Keyframe<>(-1, "value", InterpolationMode.HOLD));
        var outside = new Keyframe<>(0, 1.5, InterpolationMode.HOLD);
        expect(IllegalArgumentException.class, () -> new ActivationCurve(List.of(outside)));
        var configuration = new VoronoiMorphEffect.MorphConfiguration(VoronoiMorphParameters.defaults(),
                "target", 0, 0, VoronoiMorphEffect.ContentMode.FIXED_IMAGE);
        expect(IllegalArgumentException.class, () -> new VoronoiMorphEffect.Parameters(configuration, 1.5));
    }

    /** Checks activation curves against the reference transition and boundary behavior.
     */
    private static void checkActivation() {
        var frames = new ArrayList<>(List.of(
                new Keyframe<Double>(2, .25, InterpolationMode.LINEAR),
                new Keyframe<Double>(3, .75, InterpolationMode.SMOOTH),
                new Keyframe<Double>(5, .25, InterpolationMode.HOLD),
                new Keyframe<Double>(8, .75, InterpolationMode.LINEAR)));
        var curve = new ActivationCurve(frames);
        frames.clear();
        check(curve.keyframes().size() == 4);
        expect(UnsupportedOperationException.class, () -> curve.keyframes().clear());
        for (int i = 0; i <= 1000; i++) {
            double t = i / 1000.0;
            near(curve.evaluateActivationStrengthAtTime(2 + t), .25 + .5 * t);
            near(curve.evaluateActivationStrengthAtTime(3 + 2 * t), .75 - .5 * referenceProgress(InterpolationMode.SMOOTH, t));
            if (i < 1000) near(curve.evaluateActivationStrengthAtTime(5 + 3 * t), .25);
        }
        near(curve.evaluateActivationStrengthAtTime(-1), .25);
        near(curve.evaluateActivationStrengthAtTime(8), .75);
        near(curve.evaluateActivationStrengthAtTime(100), .75);
        expect(IllegalArgumentException.class, () -> new ActivationCurve(List.of()));
        expect(IllegalArgumentException.class, () -> new ActivationCurve(List.of(curve.keyframes().getFirst(), curve.keyframes().getFirst())));
        expect(IllegalArgumentException.class, () -> new ActivationCurve(List.of(curve.keyframes().getLast(), curve.keyframes().getFirst())));
        expect(NullPointerException.class, () -> new Keyframe<Double>(0, 0.0, null));
        for (double invalid : new double[]{-1, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            expect(IllegalArgumentException.class, () -> new Keyframe<Double>(invalid, .5, InterpolationMode.HOLD));
            expect(IllegalArgumentException.class, () -> new ActivationCurve(List.of(new Keyframe<Double>(0, invalid, InterpolationMode.HOLD))));
        }
        for (double invalid : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            expect(IllegalArgumentException.class, () -> curve.evaluateActivationStrengthAtTime(invalid));
        }
    }

    /** Checks factory boundaries, independent cubic reference and invalid intervals. */
    private static void checkActivationFactories() {
        var rise = ActivationCurve.createFadeIn(2, 4);
        var fall = ActivationCurve.createFadeOut(5, 9);
        var envelope = ActivationCurve.createFadeInHoldFadeOut(2, 4, 5, 9);
        var peak = ActivationCurve.createFadeInHoldFadeOut(2, 4, 4, 9);
        check(envelope.keyframes().size() == 4);
        check(peak.keyframes().size() == 3);
        check(peak.keyframes().get(1).transitionModeToNext() == InterpolationMode.SMOOTH);
        for (int i = 0; i <= 1000; i++) {
            double t = i / 1000.0;
            double expectedRise = referenceProgress(InterpolationMode.SMOOTH, t);
            near(rise.evaluateActivationStrengthAtTime(2 + 2 * t), expectedRise);
            near(fall.evaluateActivationStrengthAtTime(5 + 4 * t), 1 - expectedRise);
            near(envelope.evaluateActivationStrengthAtTime(2 + 2 * t), expectedRise);
            near(envelope.evaluateActivationStrengthAtTime(4 + t), 1);
            near(envelope.evaluateActivationStrengthAtTime(5 + 4 * t), 1 - expectedRise);
            near(peak.evaluateActivationStrengthAtTime(4 + 5 * t), 1 - expectedRise);
        }
        near(rise.evaluateActivationStrengthAtTime(-1), 0);
        near(rise.evaluateActivationStrengthAtTime(10), 1);
        near(fall.evaluateActivationStrengthAtTime(-1), 1);
        near(fall.evaluateActivationStrengthAtTime(10), 0);
        near(envelope.evaluateActivationStrengthAtTime(-1), 0);
        near(envelope.evaluateActivationStrengthAtTime(10), 0);
        expect(IllegalArgumentException.class, () -> ActivationCurve.createFadeIn(1, 1));
        expect(IllegalArgumentException.class, () -> ActivationCurve.createFadeOut(2, 1));
        expect(IllegalArgumentException.class, () -> ActivationCurve.createFadeInHoldFadeOut(0, 3, 2, 4));
        expect(IllegalArgumentException.class, () -> ActivationCurve.createFadeInHoldFadeOut(0, 0, 0, 1));
        expect(IllegalArgumentException.class, () -> ActivationCurve.createFadeInHoldFadeOut(0, 1, 1, 1));
        expect(IllegalArgumentException.class, () -> ActivationCurve.createFadeIn(Double.NaN, 1));
        expect(IllegalArgumentException.class, () -> ActivationCurve.createFadeOut(0, Double.POSITIVE_INFINITY));
        expect(IllegalArgumentException.class, () -> ActivationCurve.createFadeInHoldFadeOut(-1, 1, 2, 3));
    }

    /** Checks typed trajectory interpolation and endpoint extension.
     */
    private static void checkTrajectory() {
        var profile = EffectParameterPolicies.RGB_SPLIT;
        var frames = new ArrayList<Keyframe<RGBSplitEffect.Parameters>>();
        for (int i = 0; i < 257; i++) {
            frames.add(new Keyframe<>(2 + i * .25,
                    new RGBSplitEffect.Parameters(i % 2 == 0 ? .01 : .05, i % 2 == 0 ? 0 : 90), InterpolationMode.LINEAR));
        }
        for (var mode : InterpolationMode.values()) {
            var curve = profile.createParameterTrajectory(frames.stream().map(frame ->
                    new Keyframe<>(frame.seconds(), frame.value(), mode)).toList());
            for (int i = 0; i < frames.size(); i++) {
                var first = frames.get(i);
                check(curve.evaluateParametersAtTime(first.seconds()) == first.value());
                if (i == frames.size() - 1) break;
                var second = frames.get(i + 1);
                for (int j = 1; j < 16; j++) {
                    double t = j / 16.0;
                    double u = referenceProgress(mode, t);
                    var actual = curve.evaluateParametersAtTime(first.seconds() + .25 * t);
                    near(actual.shiftFraction(), (1 - u) * first.value().shiftFraction() + u * second.value().shiftFraction());
                    near(actual.directionDegrees(), first.value().directionDegrees() + u * (second.value().directionDegrees() - first.value().directionDegrees()));
                }
            }
            check(curve.evaluateParametersAtTime(-1) == frames.getFirst().value());
            check(curve.evaluateParametersAtTime(100) == frames.getLast().value());
        }
        var singleton = profile.createParameterTrajectory(List.of(frames.getFirst()));
        check(singleton.evaluateParametersAtTime(20) == frames.getFirst().value());
        expect(UnsupportedOperationException.class, () -> singleton.keyframes().clear());
        expect(IllegalArgumentException.class, () -> profile.createParameterTrajectory(List.of()));
        expect(IllegalArgumentException.class, () -> profile.createParameterTrajectory(List.of(frames.getFirst(), frames.getFirst())));
        expect(IllegalArgumentException.class, () -> singleton.evaluateParametersAtTime(Double.NaN));
        var immutable = profile.createParameterTrajectory(frames);
        frames.clear();
        check(immutable.keyframes().size() == 257);
    }

    /** Mixed intervals use an independent expanded-polynomial oracle and exact boundaries. */
    private static void checkMixedIntervals() {
        var a = new RGBSplitEffect.Parameters(0, 0);
        var b = new RGBSplitEffect.Parameters(.5, 0);
        var c = new RGBSplitEffect.Parameters(1, 0);
        var curve = EffectParameterPolicies.RGB_SPLIT.createParameterTrajectory(List.of(
                new Keyframe<>(0, a, InterpolationMode.LINEAR),
                new Keyframe<>(2, b, InterpolationMode.SMOOTH),
                new Keyframe<>(4, c, InterpolationMode.HOLD),
                new Keyframe<>(6, a, InterpolationMode.HOLD)));
        for (int i = 0; i < 1000; i++) {
            double u = i / 1000.0;
            near(curve.evaluateParametersAtTime(2 * u).shiftFraction(), .5 * u);
            near(curve.evaluateParametersAtTime(2 + 2 * u).shiftFraction(), .5 + .5 * referenceProgress(InterpolationMode.SMOOTH, u));
            check(curve.evaluateParametersAtTime(4 + 2 * u) == c);
        }
        check(curve.evaluateParametersAtTime(Math.nextDown(6.0)) == c);
        check(curve.evaluateParametersAtTime(6) == a);
        check(curve.evaluateParametersAtTime(Math.nextUp(6.0)) == a);
        check(curve.evaluateParametersAtTime(2) == b);
        expect(NullPointerException.class, () -> new Keyframe<>(0, a, null));
    }

    /** Tests the actual typed morph progress against an independent interval oracle. */
    private static void checkMorphPlaybackEquivalence() {
        double[] progress = {0, 1, .6, .6, 0, 1, 0, 1};
        var transitions = new InterpolationMode[]{InterpolationMode.LINEAR,
                InterpolationMode.LINEAR, InterpolationMode.HOLD, InterpolationMode.HOLD,
                InterpolationMode.LINEAR, InterpolationMode.LINEAR, InterpolationMode.LINEAR,
                InterpolationMode.HOLD};
        var configuration = new VoronoiMorphEffect.MorphConfiguration(VoronoiMorphParameters.defaults(),
                "target", 0, 0, VoronoiMorphEffect.ContentMode.FIXED_IMAGE);
        var frames = new ArrayList<Keyframe<VoronoiMorphEffect.Parameters>>();
        for (int i = 0; i < progress.length; i++) {
            frames.add(new Keyframe<>(i, new VoronoiMorphEffect.Parameters(configuration, progress[i]), transitions[i]));
        }
        var trajectory = EffectParameterPolicies.VORONOI_MORPH.createParameterTrajectory(frames);
        for (int i = 0; i <= 8000; i++) {
            double time = i / 1000.0;
            assertMorphProgressAtTime(trajectory, progress, transitions, time);
        }
        for (int i = 1; i < progress.length; i++) {
            for (double time : new double[]{Math.nextDown((double) i), i, Math.nextUp((double) i)}) {
                assertMorphProgressAtTime(trajectory, progress, transitions, time);
            }
        }
    }

    /** Independently computes the expected linear or held position on the test's one-second intervals.
     * @param trajectory typed parameter trajectory to evaluate
     * @param progress reference progress values or normalized progress
     * @param transitions reference outgoing transition modes
     * @param time evaluation time in seconds
     */
    private static void assertMorphProgressAtTime(ParameterTrajectory<VoronoiMorphEffect.Parameters> trajectory,
            double[] progress, InterpolationMode[] transitions, double time) {
        int index = Math.min((int) time, progress.length - 1);
        double expected = progress[index];
        if (index < progress.length - 1 && transitions[index] == InterpolationMode.LINEAR) {
            expected += (time - index) * (progress[index + 1] - progress[index]);
        }
        near(trajectory.evaluateParametersAtTime(time).progress(), expected);
    }

    /** Asserts that actual and expected numeric values agree within the test tolerance.
     * @param actual observed value
     * @param expected reference value
     */
    private static void near(double actual, double expected) {
        check(Math.abs(actual - expected) <= 2e-14);
    }

    /** Fails the verification immediately when its condition is false.
     * @param condition assertion result
     */
    private static void check(boolean condition) {
        assertions++;
        if (!condition) throw new AssertionError("Temporal curve check " + assertions);
    }

    /** Requires the supplied operation to throw the specified exception type.
     * @param type expected type or image raster type
     * @param action operation expected to fail
     */
    private static void expect(Class<? extends RuntimeException> type, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            check(type.isInstance(e));
            return;
        }
        throw new AssertionError("Expected " + type.getSimpleName());
    }
}
