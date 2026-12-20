package org.glitchlab.internal;

import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Random;
import org.glitchlab.thresholds.DoubleRange;
import org.glitchlab.thresholds.IntRange;

/** Independent arithmetic references for shared mathematical contracts. */
public final class SharedMathematicsCheck {
    /** Number of successful assertions recorded during this verification. */
    private static long assertions;

    /** Prevents construction of this static verification utility.
     */
    private SharedMathematicsCheck() { }

    /** Runs deterministic boundary and randomized reference comparisons. */
    public static void run() {
        assertions = 0;
        checkRGBReplacement();
        checkGamutReconstruction();
        checkScalarInterpolation();
        checkRangesAndPrecision();
        System.out.println("SharedMathematicsCheck: " + assertions + " assertions passed");
    }

    /** Covers every source/target channel pair, transparent RGB, alpha and fractional rounding. */
    private static void checkRGBReplacement() {
        double[] strengths = {0, Math.nextUp(0.0), .1, .25, .5, .75, .9, Math.nextDown(1.0), 1};
        for (int a = 0; a < 256; a++) {
            for (int b = 0; b < 256; b++) {
                int source = ((a ^ b) << 24) | (a << 16) | (b << 8) | a;
                // Deliberately nonzero alpha bits on the replacement: they must be ignored.
                int replacement = 0xff000000 | (b << 16) | (a << 8) | b;
                for (double strength : strengths) {
                    int forward = (int) Math.round(a + strength * (b - a));
                    int backward = (int) Math.round(b + strength * (a - b));
                    int expected = (source & 0xff000000) | (forward << 16) | (backward << 8) | forward;
                    check(ColorMath.blendRGBPreservingAlpha(source, replacement, strength) == expected,
                            "encoded RGB replacement or alpha");
                }
            }
        }
    }

    /** Compares both reconstruction contracts with an independent channel-bound calculation. */
    private static void checkGamutReconstruction() {
        Random random = new Random(3572);
        double[] boundaryLumas = {0, Math.nextUp(0.0), .5, 1, 63, 127.5, 254, Math.nextDown(255.0), 255};
        for (int i = 0; i < 100_000; i++) {
            int original = random.nextInt();
            double originalLuma = (299 * ((original >>> 16) & 255)
                    + 587 * ((original >>> 8) & 255) + 114 * (original & 255)) / 1000.0;
            double luma = i % 2 == 0 ? boundaryLumas[i % boundaryLumas.length] : random.nextDouble() * 255;
            double red = ((original >>> 16) & 255) - originalLuma;
            double green = ((original >>> 8) & 255) - originalLuma;
            double blue = (original & 255) - originalLuma;
            check(ColorMath.reconstructPixelAtLuma(original, luma, red, green, blue)
                    == referenceReconstruction(original, luma, red, green, blue), "three-difference reconstruction");
            // Independently generate differences extending well outside the channel gamut.
            red = (random.nextDouble() - .5) * 2000;
            blue = (random.nextDouble() - .5) * 2000;
            green = -(.299 * red + .114 * blue) / .587;
            check(ColorMath.reconstructPixelAtLuma(original, luma, red, blue)
                    == referenceReconstruction(original, luma, red, green, blue), "derived-green reconstruction");
        }
    }

    /** Finds the limiting channel and packs clipped integer channels using explicit bounds.
     * @param source packed pixel providing alpha
     * @param luma target encoded luma
     * @param red red difference from luma
     * @param green green difference from luma
     * @param blue blue difference from luma
     * @return packed reconstructed ARGB pixel
     */
    private static int referenceReconstruction(int source, double luma, double red, double green, double blue) {
        double[] differences = {red, green, blue};
        double scale = 1;
        for (double difference : differences) {
            if (difference > 0) scale = Math.min(scale, (255 - luma) / difference);
            else if (difference < 0) scale = Math.min(scale, -luma / difference);
        }
        int result = source & 0xff000000;
        for (int i = 0; i < differences.length; i++) {
            int value = (int) Math.max(0, Math.min(255, Math.round(luma + scale * differences[i])));
            result |= value << (16 - 8 * i);
        }
        return result;
    }

    /** Checks operation order, endpoint clamping and raw floating-point results. */
    private static void checkScalarInterpolation() {
        Random random = new Random(44181);
        for (int i = 0; i < 100_000; i++) {
            double start = (random.nextDouble() - .5) * 1e9;
            double end = (random.nextDouble() - .5) * 1e9;
            double progress = i % 7 == 0 ? 0 : i % 7 == 1 ? 1 : random.nextDouble();
            double expected = start + (end - start) * progress;
            check(Double.doubleToRawLongBits(InterpolationMath.interpolateLinearly(start, end, progress))
                    == Double.doubleToRawLongBits(expected), "linear interpolation");
            expected = Math.clamp(expected, Math.min(start, end), Math.max(start, end));
            check(Double.doubleToRawLongBits(InterpolationMath.interpolateLinearlyWithinEndpoints(start, end, progress))
                    == Double.doubleToRawLongBits(expected), "bounded linear interpolation");
        }
    }

    /** Checks inclusive membership, invalid normalized inputs and the binary64 boundary. */
    private static void checkRangesAndPrecision() {
        var doubles = new DoubleRange(-1, OptionalDouble.empty(), 2);
        var integers = new IntRange(-2, OptionalInt.empty(), 3);
        for (double value : new double[]{Double.NEGATIVE_INFINITY, -2, -1, -0.0, 0, .5, 1,
                Math.nextUp(1.0), 2, 3, Double.POSITIVE_INFINITY, Double.NaN}) {
            check(doubles.contains(value) == (value >= -1 && value <= 2), "double membership");
            boolean valid = value >= 0 && value <= 1;
            check(ParameterValidation.isNormalizedValue(value) == valid, "normalized predicate");
            try {
                ParameterValidation.validateNormalizedValue(value, "value");
                check(valid, "invalid normalized value accepted");
            } catch (IllegalArgumentException expected) {
                check(!valid, "valid normalized value rejected");
            }
        }
        for (int value : new int[]{Integer.MIN_VALUE, -3, -2, 0, 3, 4, Integer.MAX_VALUE}) {
            check(integers.contains(value) == (value >= -2 && value <= 3), "integer membership");
        }
        double boundary = InterpolationMath.DOUBLE_FRACTIONAL_PRECISION_LIMIT;
        check(boundary == Math.scalb(1.0, Double.PRECISION - 1), "binary64 threshold");
        check(Math.ulp(boundary) == 1, "whole-unit spacing at threshold");
        check(Math.ulp(Math.nextDown(boundary)) == .5, "fractional spacing below threshold");
        check(Math.nextUp(boundary) - boundary == 1, "next positive value");
    }

    /** Counts successful assertions and fails immediately at a mismatch.
     * @param condition assertion result
     * @param message diagnostic on failure
     */
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        assertions++;
    }
}
