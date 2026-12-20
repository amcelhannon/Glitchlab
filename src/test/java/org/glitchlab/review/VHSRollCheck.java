package org.glitchlab.review;

import org.glitchlab.api.EffectContext;
import org.glitchlab.effects.*;
import org.glitchlab.effects.VHSRollEffect.EdgeShape;
import org.glitchlab.internal.ProceduralRandom;
import java.awt.image.BufferedImage;
import java.util.Arrays;

/** Analytical checks for vertical sampling, phase and ownership. */
public final class VHSRollCheck {
    /** Prevents construction of this static verification utility.
     */
    private VHSRollCheck() {}

    /** Checks wrapped band motion, tapering, replay and displacement limits.
     */
    public static void run() {
        var profile = new org.glitchlab.thresholds.VHSRollThresholds();
        check(profile.bandHeightFraction().equals(new org.glitchlab.thresholds.DoubleRange(.10, java.util.OptionalDouble.of(.25), .50)), "approved height profile");
        check(profile.shiftFraction().equals(new org.glitchlab.thresholds.DoubleRange(.03, java.util.OptionalDouble.of(.12), .25)), "approved shift profile");
        check(profile.frequencyMagnitudeHz().equals(new org.glitchlab.thresholds.DoubleRange(.15, java.util.OptionalDouble.of(.50), 1.25)), "approved speed profile");
        check(profile.preferredShape() == EdgeShape.TAPERED, "approved shape preference");
        var effect = new VHSRollEffect();
        long seed = 4172;
        var input = new BufferedImage(3, 16, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 16; y++) for (int x = 0; x < 3; x++) input.setRGB(x,y,0xff000000 | y*16 << 16 | x*40);
        int[] before = pixels(input);
        double initial = ProceduralRandom.stableRandom(seed, 0, 0);
        // Put the band center at the top boundary so it straddles both ends.
        double time = 1 - initial;
        var sharp = new VHSRollEffect.Parameters(.5, .125, 1, EdgeShape.SHARP);
        var result = effect.apply(input, sharp, new EffectContext(seed,time));
        for (int y = 0; y < 16; y++) for (int x = 0; x < 3; x++) {
            int sourceY = y < 4 || y >= 12 ? Math.floorMod(y-2,16) : y;
            check(result.getRGB(x,y) == input.getRGB(x,sourceY), "sharp band or wrap incorrect");
        }
        var tapered = new VHSRollEffect.Parameters(.5, .125, 1, EdgeShape.TAPERED);
        var smooth = effect.apply(input,tapered,new EffectContext(seed,time));
        check(!Arrays.equals(pixels(result),pixels(smooth)),"taper has no effect");
        for (int y = 4; y < 12; y++) check(smooth.getRGB(0,y)==input.getRGB(0,y),"taper escaped band");
        // Half-row shift across an opaque red and transparent blue sample.
        var alpha = new BufferedImage(1,2,BufferedImage.TYPE_INT_ARGB);
        alpha.setRGB(0,0,0xffff0000); alpha.setRGB(0,1,0x000000ff);
        var half = effect.apply(alpha,new VHSRollEffect.Parameters(1,.25,0,EdgeShape.SHARP),new EffectContext(seed,0));
        check(half.getRGB(0,0)==0x80ff0000 && half.getRGB(0,1)==0x80ff0000,"premultiplied interpolation");
        var reverse = new VHSRollEffect.Parameters(.5,.125,-1,EdgeShape.SHARP);
        check(Arrays.equals(pixels(result),pixels(effect.apply(input,reverse,new EffectContext(seed,initial)))),"negative speed phase");
        for (EdgeShape shape : EdgeShape.values()) {
            var p = new VHSRollEffect.Parameters(.3,.18,.5,shape);
            var first = effect.apply(input,p,new EffectContext(seed,.25));
            effect.apply(input,p,new EffectContext(33,10));
            check(Arrays.equals(pixels(first),pixels(effect.apply(input,p,new EffectContext(seed,.25)))),"out of order replay");
            check(Arrays.equals(pixels(first),pixels(effect.apply(input,p,new EffectContext(seed,2.25)))),"periodic phase");
            var stationary = new VHSRollEffect.Parameters(.3,.18,0,shape);
            check(Arrays.equals(pixels(effect.apply(input,stationary,new EffectContext(seed,0))),pixels(effect.apply(input,stationary,new EffectContext(seed,2)))),"stationary phase");
            for (int[] dimensions : new int[][]{{1,1},{1,100},{100,1}}) effect.apply(new BufferedImage(dimensions[0],dimensions[1],BufferedImage.TYPE_INT_ARGB),p,new EffectContext(seed,1));
        }
        var zero = effect.apply(input,new VHSRollEffect.Parameters(.3,0,1,EdgeShape.SHARP),new EffectContext(seed,1));
        check(zero != input && Arrays.equals(before,pixels(zero)),"zero shift identity");
        zero.setRGB(0,0,123); check(Arrays.equals(before,pixels(input)),"input ownership");
        check(Arrays.equals(before,pixels(effect.apply(input,new VHSRollEffect.Parameters(0,.3,1,EdgeShape.TAPERED),new EffectContext(seed,1)))),"zero height identity");
        rejects(() -> new VHSRollEffect.Parameters(Double.NaN,.2,1,EdgeShape.SHARP));
        rejects(() -> new VHSRollEffect.Parameters(.2,1.1,1,EdgeShape.SHARP));
        rejects(() -> new VHSRollEffect.Parameters(.2,.2,Double.POSITIVE_INFINITY,EdgeShape.SHARP));
        rejects(() -> effect.apply(input,new VHSRollEffect.Parameters(.2,.2,Double.MAX_VALUE,EdgeShape.SHARP),new EffectContext(seed,2)));
        System.out.println("VHS roll: sharp/tapered geometry, wrap, alpha, signed speed, period, ownership, validation and replay passed");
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
     * @param task operation expected to fail
     */
    private static void rejects(Runnable task) { try {task.run();} catch (IllegalArgumentException expected) {return;} throw new AssertionError("invalid parameter accepted"); }
}
