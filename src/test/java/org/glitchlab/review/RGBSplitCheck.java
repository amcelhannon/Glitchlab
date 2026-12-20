package org.glitchlab.review;

import org.glitchlab.api.*;
import org.glitchlab.effects.*;
import org.glitchlab.internal.ProceduralRandom;
import java.awt.image.BufferedImage;
import java.util.Arrays;

/** Analytical checks of channel separation and repeatable temporal sampling. */
public final class RGBSplitCheck {
    /** Prevents construction of this static verification utility. */
    private RGBSplitCheck() { }
    /** Checks channel displacement, directional behavior, unchanged alpha, ownership and invalid parameters.
     */
    public static void run() {
        var effect = new RGBSplitEffect();
        var context = new EffectContext(4172, 1.25);
        var input = new BufferedImage(64, 48, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 48; y++) for (int x = 0; x < 64; x++)
            input.setRGB(x, y, 0xff000000 | (x * 3 << 16) | (y * 4 << 8) | x * 3);
        int[] original = pixels(input);
        double scale = .8 + .2 * ProceduralRandom.smoothRandom(context.seed(), 0, 0, context.elapsedTimeSeconds(), 3);
        var horizontal = new RGBSplitEffect.Parameters(4 / (64 * scale), 0);
        var shifted = effect.apply(input, horizontal, context);
        check(shifted.getRGB(20, 20) == (0xff000000 | (48 << 16) | (80 << 8) | 72), "Opposite channels");
        check((shifted.getRGB(0, 20) & 0xff0000) == 0, "Retained left edge");
        check((shifted.getRGB(63, 20) & 255) == 189, "Retained right edge");
        var half = effect.apply(input, new RGBSplitEffect.Parameters(2.5 / (64 * scale), 0), context);
        check(((half.getRGB(20,20) >>> 16) & 255) == 53, "Fractional channel sampling");
        var vertical = new BufferedImage(64, 48, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 48; y++) for (int x = 0; x < 64; x++)
            vertical.setRGB(x,y,0xff000000 | (y * 4 << 16) | (x * 3 << 8) | y * 4);
        check(effect.apply(vertical,new RGBSplitEffect.Parameters(3 / (48 * scale),90),context).getRGB(20,20)
                == (0xff000000 | (68 << 16) | (60 << 8) | 92), "Vertical sampling");
        var p = new RGBSplitEffect.Parameters(.1, 45);
        var first = effect.apply(input, p, context);
        check(!Arrays.equals(pixels(first), pixels(effect.apply(input,p,new EffectContext(4172,2.1)))), "Temporal variation");
        check(Arrays.equals(pixels(first),pixels(effect.apply(input,p,context))), "Out of order replay");
        check(!Arrays.equals(pixels(first), pixels(effect.apply(input,p,new EffectContext(99,1.25)))), "Seed variation");
        check(Arrays.equals(original,pixels(input)), "Input ownership");
        var identity = effect.apply(input,new RGBSplitEffect.Parameters(0,45),context);
        check(identity != input && Arrays.equals(original,pixels(identity)), "Zero shift identity");
        check(Arrays.equals(pixels(shifted),pixels(effect.apply(input,new RGBSplitEffect.Parameters(horizontal.shiftFraction(),360),context))), "Equivalent angle");
        for (int[] size : new int[][]{{1,1},{1,81},{81,1},{11,13}}) {
            var transparent = new BufferedImage(size[0],size[1],BufferedImage.TYPE_INT_ARGB);
            for (int y=0;y<size[1];y++) for (int x=0;x<size[0];x++) transparent.setRGB(x,y,(x+y)%2==0?0x80ab2390:0x00ff00ff);
            var result=effect.apply(transparent,p,context);
            int[] expected = pixels(transparent);
            int[] actual = pixels(result);
            check(result.getWidth() == size[0] && result.getHeight() == size[1], "Result dimensions");
            for (int i = 0; i < actual.length; i++) {
                check((actual[i] & 0xff00ff00) == (expected[i] & 0xff00ff00), "Green and alpha preserved");
            }
        }
        var alpha = new BufferedImage(3,1,BufferedImage.TYPE_INT_ARGB);
        alpha.setRGB(0,0,0x00ff0000); alpha.setRGB(1,0,0xff140014); alpha.setRGB(2,0,0xff140014);
        check(((effect.apply(alpha,new RGBSplitEffect.Parameters(.5/(3*scale),0),context).getRGB(1,0)>>>16)&255)==20,"No hidden red bleed");
        for (double bad : new double[]{Double.NaN,Double.POSITIVE_INFINITY,-.1,1.1}) rejects(() -> new RGBSplitEffect.Parameters(bad,0));
        for (double bad : new double[]{Double.NaN,Double.NEGATIVE_INFINITY,-1,361}) rejects(() -> new RGBSplitEffect.Parameters(.1,bad));
        System.out.println("RGB split analytical, transparency, temporal and validation checks passed");
    }
    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param image image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage image) { return image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth()); }
    /** Fails the verification immediately when its condition is false.
     * @param condition assertion result
     * @param message diagnostic on failure
     */
    private static void check(boolean condition,String message) { if (!condition) throw new AssertionError(message); }
    /** Requires the supplied invalid operation to throw IllegalArgumentException.
     * @param action operation expected to fail
     */
    private static void rejects(Runnable action) { try { action.run(); } catch (IllegalArgumentException expected) { return; } throw new AssertionError("Invalid parameter accepted"); }
}
