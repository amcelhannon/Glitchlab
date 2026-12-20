package org.glitchlab.review;

import org.glitchlab.api.EffectContext;
import org.glitchlab.effects.SignalDropoutEffect;
import org.glitchlab.effects.SignalDropoutEffect.Parameters;
import org.glitchlab.effects.SignalDropoutEffect.Mode;
import java.awt.image.BufferedImage;
import java.util.Arrays;

/** Checks persistent activation, loss and recovery, replacement colors and image ownership. */
public final class SignalDropoutCheck {
    /** Prevents construction of this static verification utility.
     */
    private SignalDropoutCheck() {}

    /** Exercises band dropout modes, alpha, deterministic replay, temporal changes and parameter bounds.
     */
    public static void run() {
        var profile = new org.glitchlab.thresholds.SignalDropoutThresholds();
        require(profile.bandHeightFraction().equals(new org.glitchlab.thresholds.DoubleRange(.025, java.util.OptionalDouble.of(.075), .20)), "approved height");
        require(profile.bandActivationProbability().equals(new org.glitchlab.thresholds.DoubleRange(.15, java.util.OptionalDouble.of(.35), .75)), "approved band activation probability");
        require(profile.strength().equals(new org.glitchlab.thresholds.DoubleRange(.35, java.util.OptionalDouble.of(.70), 1)), "approved strength");
        require(profile.preferredMode() == Mode.MIXED, "approved mode");
        var effect = new SignalDropoutEffect();
        var source = new BufferedImage(37, 41, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 41; y++) for (int x = 0; x < 37; x++)
            source.setRGB(x, y, ((x * 7 & 255) << 24) | 0x789abc);
        int[] original = pixels(source);
        var context = new EffectContext(4172, 1.25);
        for (Mode mode : Mode.values()) {
            var low = effect.apply(source, new Parameters(.075,.35,.7,mode), context);
            var high = effect.apply(source, new Parameters(.075,1,.7,mode), context);
            int[] l = pixels(low), h = pixels(high);
            int changed = 0;
            for (int i = 0; i < l.length; i++) {
                require((h[i] >>> 24) == (original[i] >>> 24), "alpha");
                if (l[i] != original[i]) { require(l[i] == h[i], "persistent selection"); changed++; }
            }
            require(changed > 0, "visible test effect");
            require(!Arrays.equals(h, pixels(effect.apply(source, new Parameters(.075,1,.7,mode), new EffectContext(4172, 2.25)))), "temporal evolution");
            require(Arrays.equals(h, pixels(effect.apply(source, new Parameters(.075,1,.7,mode), context))), "out-of-order replay");
            for (var zero : new Parameters[]{new Parameters(0,1,1,mode), new Parameters(.1,0,1,mode), new Parameters(.1,1,0,mode)}) {
                var copy = effect.apply(source, zero, context);
                require(Arrays.equals(original, pixels(copy)), "zero identity");
                require(copy.getRaster().getDataBuffer() != source.getRaster().getDataBuffer(), "ownership");
            }
            for (int[] size : new int[][]{{1,1},{1,200},{200,1}}) {
                var tiny = new BufferedImage(size[0],size[1],BufferedImage.TYPE_INT_ARGB);
                var result = effect.apply(tiny, new Parameters(.000001, 1, 1, mode), context);
                require(result.getWidth() == size[0] && result.getHeight() == size[1], "extreme dimensions");
            }
        }
        require(Arrays.equals(original,pixels(source)), "input mutation");
        // A single full-height band must at some times fully recover and at others fully drop out.
        boolean recovered = false, lost = false;
        for (int i = 0; i < 120; i++) {
            int[] dark = pixels(effect.apply(source,new Parameters(1,1,1,Mode.DARK),new EffectContext(4172,i/12.0)));
            recovered |= Arrays.equals(dark,original);
            boolean allBlack = true;
            for (int v : dark) allBlack &= (v & 0xffffff) == 0;
            if (allBlack) {
                lost = true;
                var time = new EffectContext(4172,i/12.0);
                int[] washed = pixels(effect.apply(source,new Parameters(1,1,1,Mode.WASHED_OUT),time));
                int[] noise = pixels(effect.apply(source,new Parameters(1,1,1,Mode.STATIC),time));
                for (int j = 0; j < washed.length; j++) {
                    require((washed[j] & 0xffffff) == 0xd2d2d2,"gray replacement");
                    int v = noise[j] & 255;
                    require((noise[j] & 0xffffff) == v * 0x010101,"monochrome replacement");
                }
            }
        }
        require(recovered && lost,"full recovery and dropout");
        for (double v : new double[]{-1,1.01,Double.NaN,Double.POSITIVE_INFINITY}) {
            rejects(() -> new Parameters(v,.5,.5,Mode.MIXED));
            rejects(() -> new Parameters(.1,v,.5,Mode.MIXED));
            rejects(() -> new Parameters(.1,.5,v,Mode.MIXED));
        }
        System.out.println("Signal dropout: persistent selection, temporal recovery, color replacement, alpha, zero effect, ownership and validation passed");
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
        throw new AssertionError("Invalid dropout parameters accepted");
    }
}
