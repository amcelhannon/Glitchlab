package org.glitchlab.review;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import org.glitchlab.api.EffectContext;
import org.glitchlab.effects.BitDepthReductionEffect;
import org.glitchlab.effects.BitDepthReductionEffect.Mode;

/** Checks quantization independently against the permitted output levels and luma target. */
public final class BitDepthReductionCheck {
    /** Prevents construction of this static verification utility.
     */
    private BitDepthReductionCheck() {}

    /** Checks quantization levels, ordered dithering, luma preservation, alpha and identity cases.
     */
    public static void run() {
        var effect = new BitDepthReductionEffect();
        var context = new EffectContext(42, 0);
        var input = new BufferedImage(256, 16, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 16; y++) for (int x = 0; x < 256; x++) {
            int alpha = y == 0 ? 0 : 17 * y;
            input.setRGB(x, y, alpha << 24 | x << 16 | ((x * 17 + y * 31) & 255) << 8 | ((x * 7 + y * 13) & 255));
        }
        int[] original = pixels(input);
        for (int bits = 1; bits <= 8; bits++) for (Mode mode : Mode.values()) for (boolean dither : new boolean[]{false, true}) {
            var p = new BitDepthReductionEffect.Parameters(bits, mode, dither);
            var result = effect.apply(input, p, context);
            int[] actual = pixels(result);
            require(result != input && result.getType() == BufferedImage.TYPE_INT_ARGB, "ownership");
            require(Arrays.equals(actual, pixels(effect.apply(input, p, new EffectContext(999, 100)))), "stable over time and seed");
            for (int i = 0; i < actual.length; i++) {
                int a = actual[i], b = original[i];
                require(a >>> 24 == b >>> 24, "alpha preserved");
                if (bits == 8 || b >>> 24 == 0) { require(a == b, "exact identity"); continue; }
                if (mode == Mode.RGB) {
                    for (int shift : new int[]{16, 8, 0}) {
                        int value = a >>> shift & 255;
                        require(distanceToLevel(value, bits) == 0, "RGB quantized level");
                        if (!dither) require(Math.abs(value - (b >>> shift & 255)) <= 255.0 / ((1 << bits)-1) / 2 + .5, "nearest level");
                    }
                } else {
                    double y = luma(a);
                    require(distanceToLevel(y, bits) <= .501, "target luma within rounding error");
                    double tolerance = 255.0 / ((1 << bits)-1) * (dither ? 1 : .5) + 1;
                    require(Math.abs(y - luma(b)) <= tolerance, "luma quantization bound");
                }
            }
        }
        require(Arrays.equals(original, pixels(input)), "source unchanged");
        var flat = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
        for (int y=0;y<8;y++) for(int x=0;x<8;x++) flat.setRGB(x,y,0xff808080);
        var ordered = effect.apply(flat,new BitDepthReductionEffect.Parameters(1,Mode.RGB,true),context);
        int white = 0;
        for (int y=0;y<8;y++) for(int x=0;x<8;x++) {
            int value = ordered.getRGB(x,y);
            require(value == ordered.getRGB(x%4,y%4), "Bayer periodicity");
            if (value == 0xffffffff) white++;
            else require(value == 0xff000000, "one bit output");
        }
        require(white == 32, "balanced half-tone pattern");
        var tiny = new BufferedImage(1,1,BufferedImage.TYPE_INT_ARGB);
        tiny.setRGB(0,0,0x80908070);
        require(effect.apply(tiny,new BitDepthReductionEffect.Parameters(2,Mode.LUMA,true),context).getRGB(0,0)>>>24 == 128, "tiny input");
        for (int bits : new int[]{0,9,Integer.MIN_VALUE,Integer.MAX_VALUE}) {
            try { new BitDepthReductionEffect.Parameters(bits,Mode.RGB,false); throw new AssertionError("invalid depth accepted"); }
            catch (IllegalArgumentException expected) { /* Correct rejection. */ }
        }
        try { new BitDepthReductionEffect.Parameters(4,null,false); throw new AssertionError("null mode accepted"); }
        catch (NullPointerException expected) { /* Correct rejection. */ }
        System.out.println("Bit depth reduction: all 32 settings, levels, luma bounds, dither periodicity, alpha, identity, ownership and validation passed");
    }

    /** Computes the distance to the nearest quantized shade for the selected bit count.
     * @param value value under test
     * @param bits number of quantization bits
     * @return distance in channel units
     */
    private static double distanceToLevel(double value, int bits) {
        int levels = (1 << bits)-1;
        double closest = Double.POSITIVE_INFINITY;
        for (int i=0;i<=levels;i++) closest = Math.min(closest, Math.abs(value-Math.round(255.0*i/levels)));
        return closest;
    }
    /** Calculates encoded BT.601-style luma independently of the shared production helper.
     * @param p parameters or packed input pixel
     * @return encoded luma on the 0–255 scale
     */
    private static double luma(int p) { return (299*(p>>>16&255)+587*(p>>>8&255)+114*(p&255))/1000.0; }
    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param i image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage i) { return i.getRGB(0,0,i.getWidth(),i.getHeight(),null,0,i.getWidth()); }
    /** Fails the verification immediately when its condition is false.
     * @param test assertion result
     * @param message diagnostic on failure
     */
    private static void require(boolean test, String message) { if (!test) throw new AssertionError(message); }
}
