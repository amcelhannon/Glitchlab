package org.glitchlab.review;

import org.glitchlab.api.EffectContext;
import org.glitchlab.effects.NoiseEffect;
import org.glitchlab.internal.ProceduralRandom;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Random;

/** Focused tests of the intentional Noise averaging change. */
public class NoiseTransparencyCheck {
    /** Prevents construction of this static verification utility. */
    private NoiseTransparencyCheck() { }
    /** Renderer under test. */
    private static final NoiseEffect EFFECT = new NoiseEffect();
    /** Fixed seed and elapsed time for repeatable comparisons. */
    private static final EffectContext CONTEXT = new EffectContext(42, 1.25);
    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param image image under test
     * @return independent packed pixel array
     */
    static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }
    /** Constructs the square image from the supplied packed pixels.
     * @param size square fixture side in pixels
     * @param pixels packed pixels in row-major order
     * @return independent fixture image
     */
    static BufferedImage image(int size, int[] pixels) {
        var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, size, size, pixels, 0, size);
        return image;
    }
    /** Fails the verification immediately when its condition is false.
     * @param condition assertion result
     * @param description diagnostic identifying the case
     */
    static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
    /** Applies block noise to the supplied ARGB fixture and returns its pixels for comparison.
     * @param size square fixture side in pixels
     * @param source packed source pixels
     * @param brightness maximum brightness-change fraction
     * @param blend replacement color blend strength
     * @param color whether palette color blocks are allowed
     * @param context deterministic renderer context
     * @return independent rendered ARGB pixels
     */
    static int[] render(int size, int[] source, double brightness, double blend, boolean color, EffectContext context) {
        var input = image(size, source);
        var output = EFFECT.apply(input, new NoiseEffect.Parameters(1, 1, brightness, color, blend), context);
        check(Arrays.equals(pixels(input), source), "input unchanged");
        check(input.getRaster().getDataBuffer() != output.getRaster().getDataBuffer(), "independent buffer");
        int[] result = pixels(output);
        for (int i = 0; i < source.length; i++) check((source[i] >>> 24) == (result[i] >>> 24), "opacity unchanged");
        return result;
    }
    /** Checks how partial and zero opacity contribute to block replacement colors and blending.
     */
    public static void run() {
        // Separate solid-color branch: find the first seed selecting it, then print its output
        // on a hidden-color block for exact comparison across the two snapshots.
        long seed = 0;
        while (ProceduralRandom.stableRandom(seed, 0, 1) >= .0025) seed++;
        int[] hidden = {0x00123456, 0x00abcdef, 0x00ffffff, 0x00000000};
        int[] solid = render(2, hidden, 0, 1, true, new EffectContext(seed, 0));
        check(!Arrays.equals(hidden, solid), "solid-color branch selected");
        int[] white = render(2, new int[]{0xffffffff, 0, 0, 0}, 0, 1, false, CONTEXT);
        check(Arrays.equals(white, new int[]{0xffffffff, 0x00ffffff, 0x00ffffff, 0x00ffffff}), "hidden black ignored");
        int[] partial = render(2, new int[]{0xffff0000, 0x800000ff, 0x0000ff00, 0}, 0, 1, false, CONTEXT);
        check(Arrays.equals(partial, new int[]{0xffa90055, 0x80a90055, 0x00a90055, 0x00a90055}), "partial alpha weighted");
        check(Arrays.equals(hidden, render(2, hidden, 1, 1, false, CONTEXT)), "fully transparent block unchanged even with brightness adjustment");
        check(Arrays.equals(hidden, render(2, hidden, 1, 0, true, CONTEXT)), "zero blend unchanged");
        System.out.println("PASS: white/transparent black, partially transparent colors, entirely transparent block, zero blend, opacity and ownership");
        var rng = new Random(5911);
        for (int trial = 0; trial < 1024; trial++) {
            int size = 1 + rng.nextInt(31);
            int[] source = new int[size * size];
            double blend = trial % 3 == 0 ? 1 : rng.nextDouble();
            long[] sum = new long[3];
            long total = 0;
            for (int i = 0; i < source.length; i++) {
                source[i] = rng.nextInt();
                if (trial % 11 == 0) source[i] &= 0x00ffffff;
                if (trial % 11 == 1) source[i] |= 0xff000000;
                int opacity = source[i] >>> 24;
                total += opacity;
                for (int c = 0; c < 3; c++) sum[c] += (long)opacity * ((source[i] >>> (8*c)) & 255);
            }
            int[] expected = source.clone();
            if (total > 0) {
                for (int i = 0; i < source.length; i++) {
                    expected[i] = source[i] & 0xff000000;
                    for (int c = 0; c < 3; c++) {
                        int value = (source[i] >>> (8*c)) & 255;
                        int average = (int)(sum[c]/total);
                        expected[i] |= (int)Math.round(value + blend * (average - value)) << (8*c);
                    }
                }
            }
            check(Arrays.equals(expected, render(size, source, 0, blend, false, CONTEXT)), "weighted mean reference trial " + trial);
        }
        System.out.println("PASS: 1,024 weighted-mean reference cases with varying opacity, sizes and blend strength");
    }
}
