package org.glitchlab.review;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import org.glitchlab.api.EffectContext;
import org.glitchlab.effects.ChromaSubsamplingEffect;
import org.glitchlab.effects.ChromaSubsamplingEffect.Mode;

/** Checks alpha-weighted cell averaging, reconstruction, luma and deterministic ownership. */
public final class ChromaSubsamplingCheck {
    /** Renderer under test. */
    private static final ChromaSubsamplingEffect EFFECT = new ChromaSubsamplingEffect();
    /** Fixed seed and elapsed time for repeatable comparisons. */
    private static final EffectContext CONTEXT = new EffectContext(42, 0);
    /** Prevents construction of this static verification utility.
     */
    private ChromaSubsamplingCheck() {}

    /** Exercises sharp and smooth reconstruction, luma and alpha preservation, extremes and invalid parameters.
     */
    public static void run() {
        var source = new BufferedImage(17, 11, BufferedImage.TYPE_INT_ARGB);
        for (int y=0;y<11;y++) for (int x=0;x<17;x++) {
            int alpha = (x*37+y*23)&255;
            source.setRGB(x,y,alpha<<24 | ((x*31+y*7)&255)<<16 | ((x*11+y*29)&255)<<8 | ((x*47+y*17)&255));
        }
        int[] original = pixels(source);
        for (Mode mode : Mode.values()) for (double fx : new double[]{0, .01, .24, 1})
            for (double fy : new double[]{0, .01, .37, 1}) for (double strength : new double[]{0, .5, 1}) {
                var p = new ChromaSubsamplingEffect.Parameters(fx, fy, strength, mode);
                var result = EFFECT.apply(source,p,CONTEXT);
                int[] actual = pixels(result);
                require(result != source && result.getType() == BufferedImage.TYPE_INT_ARGB, "fresh ARGB output");
                require(Arrays.equals(actual,pixels(EFFECT.apply(source,p,new EffectContext(888,13)))), "time and seed independent");
                for (int i=0;i<actual.length;i++) {
                    require(actual[i]>>>24 == original[i]>>>24, "alpha");
                    require(Math.abs(luma(actual[i])-luma(original[i])) <= .500001, "luma rounding bound");
                    if (original[i]>>>24 == 0 || strength == 0 || (Math.round(fx*17)<=1 && Math.round(fy*11)<=1))
                        require(actual[i]==original[i], "exact identity");
                }
            }
        require(Arrays.equals(original,pixels(source)), "source immutable");
        // Red offsets and green offsets yield equal luma, so average chroma can be predicted without gamut contraction.
        var line = new BufferedImage(5,1,BufferedImage.TYPE_INT_ARGB);
        for (int x=0;x<5;x++) line.setRGB(x,0,x<2?0xffac6a80:0xff548e80);
        var sharp = EFFECT.apply(line,new ChromaSubsamplingEffect.Parameters(.4,0,1,Mode.SHARP),CONTEXT);
        var smooth = EFFECT.apply(line,new ChromaSubsamplingEffect.Parameters(.4,0,1,Mode.INTERPOLATED),CONTEXT);
        require(Arrays.equals(pixels(sharp),pixels(line)), "constant chroma in each sharp cell including partial edge");
        require(red(smooth.getRGB(1,0)) < red(line.getRGB(1,0)) && red(smooth.getRGB(2,0)) > red(line.getRGB(2,0)), "center interpolation");
        require(smooth.getRGB(0,0)==line.getRGB(0,0) && smooth.getRGB(4,0)==line.getRGB(4,0), "edge extension");
        var alpha = new BufferedImage(3,1,BufferedImage.TYPE_INT_ARGB);
        alpha.setRGB(0,0,0xffa07080); alpha.setRGB(1,0,0x0000ff00); alpha.setRGB(2,0,0xffa07080);
        for (Mode mode : Mode.values()) require(Arrays.equals(pixels(alpha),pixels(EFFECT.apply(alpha,new ChromaSubsamplingEffect.Parameters(1,1,1,mode),CONTEXT))), "hidden transparent chroma excluded");
        // Independently calculate alpha-weighted red chroma for a two-pixel cell.
        alpha = new BufferedImage(2,1,BufferedImage.TYPE_INT_ARGB);
        alpha.setRGB(0,0,0xffa07080); alpha.setRGB(1,0,0x80509080);
        for (Mode mode : Mode.values()) {
            var out = EFFECT.apply(alpha,new ChromaSubsamplingEffect.Parameters(1,0,1,mode),CONTEXT);
            double mean = (255*(red(alpha.getRGB(0,0))-luma(alpha.getRGB(0,0)))+128*(red(alpha.getRGB(1,0))-luma(alpha.getRGB(1,0))))/383;
            for (int x=0;x<2;x++) require(Math.abs(red(out.getRGB(x,0))-luma(alpha.getRGB(x,0))-mean)<=.500001, "weighted cell mean");
        }
        for (double invalid : new double[]{-1,1.1,Double.NaN,Double.POSITIVE_INFINITY}) {
            rejects(() -> new ChromaSubsamplingEffect.Parameters(invalid,0,1,Mode.SHARP));
            rejects(() -> new ChromaSubsamplingEffect.Parameters(0,invalid,1,Mode.SHARP));
            rejects(() -> new ChromaSubsamplingEffect.Parameters(0,0,invalid,Mode.SHARP));
        }
        try { new ChromaSubsamplingEffect.Parameters(0,0,1,null); throw new AssertionError("null mode"); }
        catch (NullPointerException expected) { /* correct rejection */ }
        var tiny = new BufferedImage(1,1,BufferedImage.TYPE_INT_ARGB);
        tiny.setRGB(0,0,0x81817263);
        require(EFFECT.apply(tiny,new ChromaSubsamplingEffect.Parameters(1,1,1,Mode.INTERPOLATED),CONTEXT).getRGB(0,0)==tiny.getRGB(0,0), "tiny identity");
        System.out.println("Chroma subsampling: 96 settings, alpha-weighted cell means, center interpolation, partial edges, luma, identity, deterministic ownership and validation passed");
    }
    /** Extracts the unsigned red byte from a packed ARGB pixel.
     * @param p packed ARGB pixel
     * @return unsigned red channel
     */
    private static int red(int p) { return p>>>16&255; }
    /** Calculates encoded BT.601-style luma independently of the shared production helper.
     * @param p parameters or packed input pixel
     * @return encoded luma on the 0–255 scale
     */
    private static double luma(int p) { return (299*red(p)+587*(p>>>8&255)+114*(p&255))/1000.0; }
    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param i image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage i) { return i.getRGB(0,0,i.getWidth(),i.getHeight(),null,0,i.getWidth()); }
    /** Fails the verification immediately when its condition is false.
     * @param test assertion result
     * @param name diagnostic identifying the case
     */
    private static void require(boolean test,String name) { if (!test) throw new AssertionError(name); }
    /** Requires the supplied invalid operation to throw IllegalArgumentException.
     * @param r operation expected to fail
     */
    private static void rejects(Runnable r) { try { r.run(); throw new AssertionError("invalid accepted"); } catch (IllegalArgumentException expected) { /* correct rejection */ } }
}
