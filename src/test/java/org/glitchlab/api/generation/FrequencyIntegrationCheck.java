package org.glitchlab.api.generation;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;
import java.util.OptionalDouble;
import java.util.Random;
import java.util.function.DoubleFunction;
import org.glitchlab.api.*;
import org.glitchlab.api.stack.*;
import org.glitchlab.effects.*;
import org.glitchlab.internal.InterpolationMath;
import org.glitchlab.internal.KeyframeMath;
import org.glitchlab.internal.ProceduralRandom;

/** Independent phase integration and renderer checks; test constants are fixtures. */
public final class FrequencyIntegrationCheck {
    /** Number of successful assertions recorded during this verification. */
    private static int assertions;
    /** Prevents construction of this stateless test entry point. */
    private FrequencyIntegrationCheck() {}

    /** Runs analytical, quadrature, precision and renderer checks; prints the assertion count.
     * @throws AssertionError if a reference result or required rejection does not match
     */
    public static void run() {
        assertions = 0;
        var linear = List.of(new Keyframe<>(0, 1.0, InterpolationMode.LINEAR), new Keyframe<>(2, 3.0, InterpolationMode.HOLD));
        var smooth = List.of(new Keyframe<>(0, 1.0, InterpolationMode.SMOOTH), new Keyframe<>(2, 3.0, InterpolationMode.HOLD));
        near(integral(linear, 2, 0), 4);
        near(integral(linear, 1, 0), 1.5);
        near(integral(smooth, 1, 0), 1.375);
        near(integral(smooth, 2, 0), 4);
        var mixed = List.of(new Keyframe<>(1, 2.0, InterpolationMode.LINEAR),
                new Keyframe<>(3, 0.0, InterpolationMode.HOLD),
                new Keyframe<>(4, -2.0, InterpolationMode.SMOOTH),
                new Keyframe<>(6, 2.0, InterpolationMode.HOLD));
        near(integral(mixed, .5, .25), 1.5);
        near(integral(mixed, 3, .25), 4.5);
        near(integral(mixed, 4, .25), 4.5);
        near(integral(mixed, 5, .25), 3.25);
        near(integral(mixed, 6, .25), 4.5);
        near(integral(mixed, 7, .25), 6.5);
        near(integral(List.of(new Keyframe<>(0, Double.MAX_VALUE, InterpolationMode.LINEAR),
                new Keyframe<>(2, -Double.MAX_VALUE, InterpolationMode.HOLD)), 2, 0), 0);
        rejects(() -> integral(List.of(new Keyframe<>(0, Double.MAX_VALUE, InterpolationMode.HOLD)), 2, 0));
        // Preserve the original addition order: with an initial 2^53, adding one
        // rounds away before the cancelling interval. Adding the offset at the end
        // would produce a different numerical result. This tests the generic integral,
        // not a renderable phase (the renderer has a stricter precision limit).
        double largeInitial = 0x1.0p53;
        var cancelling = List.of(new Keyframe<>(0, 1.0, InterpolationMode.HOLD),
                new Keyframe<>(1, -largeInitial, InterpolationMode.HOLD),
                new Keyframe<>(2, 0.0, InterpolationMode.HOLD));
        check(Double.doubleToLongBits(integral(cancelling, 2, largeInitial)) == Double.doubleToLongBits(0.0));
        rejects(() -> integral(List.of(new Keyframe<>(0, Double.MAX_VALUE, InterpolationMode.HOLD)), 0, 2));
        // Independently integrate cubic/linear/hold intervals using Simpson quadrature.
        var random = new Random(8412);
        for (int i = 0; i < 600; i++) {
            double a = random.nextDouble(-5, 5), b = random.nextDouble(-5, 5);
            double duration = random.nextDouble(.1, 4), fraction = random.nextDouble();
            for (var mode : InterpolationMode.values()) {
                var keys = List.of(new Keyframe<>(0, a, mode), new Keyframe<>(duration, b, InterpolationMode.HOLD));
                double mid = referenceFrequency(a, b, fraction / 2, mode);
                double right = referenceFrequency(a, b, fraction, mode);
                double reference = duration * fraction * (a + 4 * mid + right) / 6;
                near(integral(keys, duration * fraction, 0), reference);
            }
        }
        var image = new BufferedImage(39, 31, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) image.setRGB(x,y,random.nextInt());
        verifyRenderer(EffectParameterPolicies.VHS_ROLL, f -> new VHSRollEffect.Parameters(.5, .2, f, VHSRollEffect.EdgeShape.TAPERED), image, true);
        verifyRenderer(EffectParameterPolicies.WAVE_DISTORTION, f -> new WaveDistortionEffect.Parameters(.17, 2, f, WaveDistortionEffect.Axis.BOTH, WaveDistortionEffect.EdgeBehavior.WRAPPED), image, true);
        verifyRenderer(EffectParameterPolicies.JITTER, f -> new JitterEffect.Parameters(.3, f, JitterEffect.Mode.WRAPPED), image, false);
        double limit = InterpolationMath.DOUBLE_FRACTIONAL_PRECISION_LIMIT;
        rejects(() -> new EffectContext(1, 0, OptionalDouble.of(limit)));
        rejects(() -> new EffectContext(1, 0, OptionalDouble.of(-limit)));
        rejects(() -> new EffectContext(1, 0, OptionalDouble.of(Double.NaN)));
        rejects(() -> ProceduralRandom.smoothSignedRandomAtControlPosition(1,2,3,-.1));
        rejects(() -> ProceduralRandom.smoothSignedRandomAtControlPosition(1,2,3,limit));
        for (double position : new double[]{0,.2,1.7,12.3,10000.125,Math.nextDown(limit)}) {
            check(Double.doubleToLongBits(ProceduralRandom.smoothSignedRandomAtControlPosition(1,2,3,position)) ==
                    Double.doubleToLongBits(ProceduralRandom.smoothSignedRandom(1,2,3,position,1)));
        }
        System.out.println("FrequencyIntegrationCheck: " + assertions + " assertions passed");
    }

    /**
     * Integrates scalar frequency fixtures with the same initial-offset convention as playback.
     * @param frames ordered frequency keyframes in Hz
     * @param time nonnegative elapsed seconds
     * @param offset nonnegative renderer offset in seconds
     * @return accumulated cycles
     * @throws IllegalArgumentException if integration is nonfinite
     */
    private static double integral(List<Keyframe<Double>> frames, double time, double offset) {
        return KeyframeMath.integrateKeyframeValues(frames, Double::doubleValue, time, frames.getFirst().value() * offset);
    }

    /**
     * Independent polynomial reference used by Simpson quadrature, without production interpolation helpers.
     * @param start initial frequency in Hz
     * @param end final frequency in Hz
     * @param u normalized elapsed interval fraction
     * @param mode interpolation under test
     * @return reference frequency at u
     */
    private static double referenceFrequency(double start, double end, double u, InterpolationMode mode) {
        double w = switch(mode) {case HOLD -> 0; case LINEAR -> u; case SMOOTH -> 3*u*u-2*u*u*u;};
        return start * (1-w) + end*w;
    }

    /**
     * Compares scheduled motion to direct renderer calls at independently calculated cycle positions.
     * Checks activation gaps, seeking, offsets, previews and constant-frequency parity.
     * @param policy typed effect policy under test
     * @param parameter constructs parameters from a frequency in Hz
     * @param image unchanged test image
     * @param signed whether the effect accepts negative frequency
     * @param <P> effect parameter type
     * @throws AssertionError if a context or image differs from its reference
     */
    private static <P> void verifyRenderer(EffectParameterPolicy<P> policy, DoubleFunction<P> parameter,
            BufferedImage image, boolean signed) {
        double finalRate = signed ? -1 : 0;
        var trajectory = policy.createParameterTrajectory(List.of(new Keyframe<>(0, parameter.apply(1), InterpolationMode.LINEAR),
                new Keyframe<>(2, parameter.apply(3), InterpolationMode.HOLD), new Keyframe<>(3, parameter.apply(finalRate), InterpolationMode.HOLD)));
        rejects(() -> trajectory.calculateAccumulatedCyclesAtTime(1, -1));
        rejects(() -> trajectory.calculateAccumulatedCyclesAtTime(1, Double.POSITIVE_INFINITY));
        var activation = new ActivationCurve(List.of(new Keyframe<>(0, 1.0, InterpolationMode.HOLD),
                new Keyframe<>(1.5, 0.0, InterpolationMode.HOLD), new Keyframe<>(2.5, 1.0, InterpolationMode.HOLD)));
        var entry = new EffectStackEntry<>(712, .25, trajectory, EffectRegion.FULL_IMAGE, 5, activation);
        check(EffectStepFactory.createEffectStepAtTime(entry, 4.9).isEmpty());
        check(EffectStepFactory.createEffectStepAtTime(entry, 7).isEmpty());
        // Query intentionally out of order; independent renderer at rate 1 reproduces phase.
        for (double local : new double[]{4,0,1,2.5,3,4,.25,0}) {
            double expected = .25 + (local <= 2 ? local + local*local/2 : local <= 3 ? 4+3*(local-2) : 7+finalRate*(local-3));
            var step = EffectStepFactory.createEffectStepAtTime(entry, 5+local).orElseThrow();
            near(step.context().accumulatedCycles().orElseThrow(), expected);
            var independent = policy.getDefinition().getOrdinaryRenderer().apply(image, parameter.apply(1), new EffectContext(712, expected));
            check(Arrays.equals(pixels(step.apply(image)), pixels(independent)));
        }
        var preview = EffectStepFactory.createPreviewEffectStep(entry, 6, 1).orElseThrow();
        check(preview.context().accumulatedCycles().isEmpty());
        var direct = policy.getDefinition().getOrdinaryRenderer().apply(image, parameter.apply(finalRate), new EffectContext(712,1.25));
        check(Arrays.equals(pixels(preview.apply(image)), pixels(direct)));
        for (double rate : new double[]{0,1, signed ? -2 : 2}) {
            var constant = policy.createParameterTrajectory(List.of(new Keyframe<>(0, parameter.apply(rate), InterpolationMode.SMOOTH),
                    new Keyframe<>(3, parameter.apply(rate), InterpolationMode.HOLD)));
            var simple = new EffectStackEntry<>(712,.25,constant,EffectRegion.FULL_IMAGE);
            var step = EffectStepFactory.createEffectStepAtTime(simple,2.5).orElseThrow();
            check(step.context().accumulatedCycles().isEmpty());
            check(Arrays.equals(pixels(step.apply(image)), pixels(policy.getDefinition().getOrdinaryRenderer().apply(image,parameter.apply(rate),new EffectContext(712,2.75)))));
        }
    }

    /**
     * Extracts a separate pixel array so rendering results can be compared without aliasing.
     * @param image image to inspect
     * @return independent row-major ARGB pixel snapshot for exact equality checks
     */
    private static int[] pixels(BufferedImage image) { return image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth()); }
    /**
     * Compares numerical results with a relative tolerance and an absolute floor near zero.
     * @param actual computed value
     * @param expected independent reference value
     * @throws AssertionError if the tolerance is exceeded or a result is nonfinite
     */
    private static void near(double actual, double expected) { check(Math.abs(actual-expected) <= 1e-11*Math.max(1,Math.abs(expected))); }
    /**
     * Counts a successful assertion, failing immediately on a mismatch.
     * @param condition assertion predicate
     * @throws AssertionError if condition is false
     */
    private static void check(boolean condition) { if (!condition) throw new AssertionError("Frequency integration assertion " + assertions); assertions++; }
    /**
     * Checks that an invalid numerical input is rejected rather than silently accepted.
     * @param action operation expected to throw IllegalArgumentException
     * @throws AssertionError if the operation returns normally
     */
    private static void rejects(Runnable action) { try { action.run(); } catch (IllegalArgumentException expected) { assertions++; return; } throw new AssertionError("Invalid phase accepted"); }
}
