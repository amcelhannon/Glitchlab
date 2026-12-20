package org.glitchlab.review;

import org.glitchlab.api.EffectContext;
import org.glitchlab.effects.BlockCorruptionEffect;
import org.glitchlab.effects.BlockCorruptionEffect.Mode;
import java.awt.image.BufferedImage;
import java.util.Arrays;

/** Checks bounded fragment copying, stable activation and independent image ownership. */
public final class BlockCorruptionCheck {
    /** Prevents construction of this static verification utility.
     */
    private BlockCorruptionCheck() {}
    /** Checks paired block replacement and rotation, partial edge blocks, deterministic output and ownership.
     */
    public static void run() {
        var effect = new BlockCorruptionEffect();
        var context = new EffectContext(4172, 1.25);
        var source = new BufferedImage(59, 41, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 41; y++) for (int x = 0; x < 59; x++)
            source.setRGB(x, y, ((x + y + 100) << 24) | (x << 16) | (y << 8) | 77);
        int[] original = pixels(source);
        for (Mode mode : Mode.values()) {
            var low = effect.apply(source, new BlockCorruptionEffect.Parameters(.1,.3,.2,mode), context);
            var high = effect.apply(source, new BlockCorruptionEffect.Parameters(.1,1,.2,mode), context);
            var later = effect.apply(source, new BlockCorruptionEffect.Parameters(.1,.3,.2,mode), new EffectContext(4172, 4));
            var again = effect.apply(source, new BlockCorruptionEffect.Parameters(.1,.3,.2,mode), context);
            check(Arrays.equals(pixels(low), pixels(again)), "out-of-order replay");
            check(!Arrays.equals(pixels(high), original), "effect changed pixels");
            check(low.getRaster().getDataBuffer() != source.getRaster().getDataBuffer(), "ownership");
            check(later.getWidth() == 59, "dimensions");
            int[] a = pixels(low), b = pixels(high);
            for (int i = 0; i < a.length; i++) if (a[i] != original[i]) check(a[i] == b[i], "persistent activation");
            check(Arrays.equals(original, pixels(effect.apply(source, new BlockCorruptionEffect.Parameters(.1,0,.2,mode), context))), "zero coverage");
            for (int[] dim : new int[][]{{1,1},{1,101},{103,1},{3,7}}) {
                var tiny = new BufferedImage(dim[0],dim[1],BufferedImage.TYPE_INT_ARGB);
                effect.apply(tiny, new BlockCorruptionEffect.Parameters(1,1,1,mode), context);
            }
        }
        var repeated = effect.apply(source, new BlockCorruptionEffect.Parameters(.1,1,.2,Mode.REPETITION), context);
        var displaced = effect.apply(source, new BlockCorruptionEffect.Parameters(.1,1,.2,Mode.DISPLACEMENT), context);
        for (var result : new BufferedImage[]{repeated,displaced}) {
            for (int y = 0; y < 41; y++) for (int x = 0; x < 59; x++) {
                int p = result.getRGB(x,y), sx = (p >>> 16) & 255, sy = (p >>> 8) & 255;
                check(Math.abs(sx-x) <= 11 && Math.abs(sy-y) <= 8, "offset bound");
                check(source.getRGB(sx,sy) == p, "exact ARGB source copy");
            }
        }
        for (int y = 0; y < 41; y++) for (int x = 0; x + 4 < 59; x += 8)
            check(repeated.getRGB(x,y) == repeated.getRGB(x+4,y), "repeated fragment");
        var color = effect.apply(source, new BlockCorruptionEffect.Parameters(.1,1,0,Mode.COLOR_CORRUPTION), context);
        for (int y = 0; y < 41; y++) for (int x = 0; x < 59; x++) {
            int p = source.getRGB(x,y), q = color.getRGB(x,y), rgb = p & 0xffffff;
            check((q >>> 24) == (p >>> 24), "alpha");
            check((q & 0xffffff) == (((rgb << 8) | (rgb >>> 16)) & 0xffffff)
                    || (q & 0xffffff) == (((rgb >>> 8) | (rgb << 16)) & 0xffffff), "color permutation");
        }
        check(Arrays.equals(original,pixels(source)), "input immutability");
        for (double bad : new double[]{Double.NaN,Double.POSITIVE_INFINITY,0,-1,1.1}) {
            try { new BlockCorruptionEffect.Parameters(bad,.3,.2,Mode.MIXED); throw new AssertionError("Invalid size accepted"); }
            catch (IllegalArgumentException expected) { }
        }
        System.out.println("Block corruption: all modes, bounded offsets, repetition, ARGB copying, stable activation, replay, validation and extreme sizes passed");
    }
    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param image image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth());
    }
    /** Fails the verification immediately when its condition is false.
     * @param condition assertion result
     * @param message diagnostic on failure
     */
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
