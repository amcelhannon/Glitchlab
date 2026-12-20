package org.glitchlab.review;

import org.glitchlab.api.EffectContext;
import org.glitchlab.effects.JitterEffect;
import org.glitchlab.effects.JitterEffect.Mode;
import org.glitchlab.internal.ProceduralRandom;
import java.awt.image.BufferedImage;
import java.util.Arrays;

/** Synthetic geometry, alpha, validation and temporal checks for the three jitter modes. */
public final class JitterCheck {
    /** Prevents construction of this static verification utility.
     */
    private JitterCheck() {}

    /** Checks displacement modes, temporal continuity, alpha-aware sampling and validation.
     */
    public static void run() {
        var effect = new JitterEffect();
        var context = new EffectContext(4172, .125);
        var image = new BufferedImage(40, 30, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 30; y++) for (int x = 0; x < 40; x++)
            image.setRGB(x, y, 0xff000000 | x * 5 << 16 | y * 7 << 8);
        int[] original = pixels(image);
        for (Mode mode : Mode.values()) {
            var p = new JitterEffect.Parameters(.3, 4, mode);
            var a = effect.apply(image, p, context);
            var b = effect.apply(image, p, new EffectContext(4172, .875));
            require(!Arrays.equals(pixels(a), pixels(b)), "time variation: " + mode);
            require(Arrays.equals(pixels(a), pixels(effect.apply(image, p, context))), "out-of-order replay");
            require(Arrays.equals(original, pixels(image)), "input mutation");
            require(a.getRaster().getDataBuffer() != image.getRaster().getDataBuffer(), "shared ownership");
            require(Arrays.equals(original, pixels(effect.apply(image, new JitterEffect.Parameters(0, 4, mode), context))), "zero shift");
            var frozen = new JitterEffect.Parameters(.3, 0, mode);
            require(Arrays.equals(pixels(effect.apply(image, frozen, context)), pixels(effect.apply(image, frozen, new EffectContext(4172, 12)))), "zero frequency");
            for (int y = 0; y < 30; y++) for (int x = 0; x < 40; x++) {
                int value = a.getRGB(x, y);
                if (mode == Mode.HORIZONTAL) require((value & 0xff00) == (image.getRGB(x,y) & 0xff00), "horizontal preserves rows");
                if (mode == Mode.VERTICAL) require((value & 0xff0000) == (image.getRGB(x,y) & 0xff0000), "vertical preserves columns");
                require(value >>> 24 == 255, "opaque alpha");
            }
            for (int[] size : new int[][]{{1,1},{1,37},{37,1}}) {
                var tiny = new BufferedImage(size[0],size[1],BufferedImage.TYPE_INT_ARGB);
                tiny.setRGB(0,0,0x87442211);
                var result = effect.apply(tiny,p,context);
                require(result.getWidth()==size[0] && result.getHeight()==size[1], "tiny dimensions");
                if (size[0]==1 && size[1]==1) require(result.getRGB(0,0)==tiny.getRGB(0,0), "single pixel");
            }
        }
        // Select a seed with a positive horizontal displacement and force a half-pixel shift.
        long seed = 0;
        while (seed < 10_000) {
            double candidate = 2 * ProceduralRandom.stableRandom(seed,0,0) - 1;
            if (candidate >= .5 && (1 / (2 * candidate)) * candidate * 2 == 1) break;
            seed++;
        }
        require(seed < 10_000, "No suitable deterministic half-pixel fixture found");
        double motion = 2*ProceduralRandom.stableRandom(seed,0,0)-1;
        var strip = new BufferedImage(2,1,BufferedImage.TYPE_INT_ARGB);
        strip.setRGB(0,0,0x0000ff00); strip.setRGB(1,0,0xffff0000);
        var half = effect.apply(strip,new JitterEffect.Parameters(.5/(2*motion),0,Mode.HORIZONTAL),new EffectContext(seed,0));
        require(half.getRGB(0,0)==strip.getRGB(0,0), "retained exposed edge");
        require(half.getRGB(1,0)==0x80ff0000, "premultiplied half-pixel color");
        var wrapped = effect.apply(strip,new JitterEffect.Parameters(.5/(2*motion),0,Mode.WRAPPED),new EffectContext(seed,0));
        require(wrapped.getRGB(0,0)==0x80ff0000 && wrapped.getRGB(1,0)==0x80ff0000, "wrapped half-pixel sampling");
        var whole = effect.apply(strip,new JitterEffect.Parameters(1/(2*motion),0,Mode.WRAPPED),new EffectContext(seed,0));
        require(whole.getRGB(0,0)==strip.getRGB(1,0) && whole.getRGB(1,0)==strip.getRGB(0,0), "exact wrapped integer pixels");
        for (double invalid : new double[]{-1, Double.NaN, Double.POSITIVE_INFINITY}) {
            rejects(() -> new JitterEffect.Parameters(invalid,4,Mode.HORIZONTAL));
            rejects(() -> new JitterEffect.Parameters(.1,invalid,Mode.HORIZONTAL));
        }
        rejects(() -> new JitterEffect.Parameters(1.1,4,Mode.HORIZONTAL));
        rejects(() -> effect.apply(image,new JitterEffect.Parameters(.1,4,Mode.HORIZONTAL),new EffectContext(0,Double.MAX_VALUE)));
        System.out.println("Jitter: three modes, axis geometry, retained/wrapped edges, alpha interpolation, validation, ownership and temporal replay passed");
    }
    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param image image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage image) { return image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth()); }
    /** Fails the verification immediately when its condition is false.
     * @param value assertion result
     * @param message diagnostic on failure
     */
    private static void require(boolean value,String message) { if (!value) throw new AssertionError(message); }
    /** Requires the supplied invalid operation to throw IllegalArgumentException.
     * @param action operation expected to fail
     */
    private static void rejects(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException expected) { return; }
        throw new AssertionError("Invalid jitter parameters accepted");
    }
}
