package org.glitchlab.review;

import org.glitchlab.api.*;
import org.glitchlab.effects.*;
import org.glitchlab.effects.DeadPixelEffect.ColorMode;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.List;

/** Analytical checks for persistent pixels, unique lines, and ownership. */
public final class DeadPixelCheck {
    /** Prevents construction of this static verification utility.
     */
    private DeadPixelCheck() {}
    /** Exercises distinct row and column selection, individual pixel damage, replay and bounds.
     */
    public static void run() {
        var effect = new DeadPixelEffect();
        var context = new EffectContext(4172, 1.25);
        var source = new BufferedImage(240, 160, BufferedImage.TYPE_INT_ARGB);
        int original = 0xff818283;
        for (int y = 0; y < source.getHeight(); y++) for (int x = 0; x < source.getWidth(); x++) source.setRGB(x,y,original);
        int[] baseline = pixels(source);
        var low = effect.apply(source,new DeadPixelEffect.Parameters(.005,0,0,ColorMode.MIXED),context);
        var high = effect.apply(source,new DeadPixelEffect.Parameters(.02,0,0,ColorMode.MIXED),context);
        int count = 0, highCount = 0;
        int[] a = pixels(low), b = pixels(high);
        for (int i = 0; i < a.length; i++) {
            if (a[i] != original) { count++; check(a[i] == b[i],"Pixel identity changed"); }
            if (b[i] != original) highCount++;
        }
        check(count > 100 && count < 300 && highCount > count,"Density sample");
        var rows = effect.apply(source,new DeadPixelEffect.Parameters(0,4,0,ColorMode.BLACK),context);
        var moreRows = effect.apply(source,new DeadPixelEffect.Parameters(0,8,0,ColorMode.BLACK),context);
        var cols = effect.apply(source,new DeadPixelEffect.Parameters(0,0,5,ColorMode.BLACK),context);
        check(changed(baseline,pixels(rows)) == 4*240 && changed(baseline,pixels(cols)) == 5*160,"Unique line counts");
        check(changed(baseline,pixels(moreRows)) == 8*240,"Expanded row count");
        int[] r = pixels(rows), m = pixels(moreRows);
        for (int i = 0; i < r.length; i++) if (r[i] != original) check(r[i] == m[i],"Row identity changed");
        var both = new DeadPixelEffect.Parameters(0,4,5,ColorMode.BLACK);
        check(changed(baseline,pixels(effect.apply(source,both,context))) == 4*240+5*160-20,"Line intersections");
        var mixed = new DeadPixelEffect.Parameters(.01,3,2,ColorMode.MIXED);
        var first = effect.apply(source,mixed,context);
        check(Arrays.equals(pixels(first),pixels(effect.apply(source,mixed,new EffectContext(4172,999)))),"Damage moved over time");
        check(!Arrays.equals(pixels(first),pixels(effect.apply(source,mixed,new EffectContext(99,1.25)))),"Seed ignored");
        check(Arrays.equals(baseline,pixels(source)),"Input mutated");
        check(first.getRaster().getDataBuffer() != source.getRaster().getDataBuffer(),"Aliased output");
        check(Arrays.equals(baseline,pixels(effect.apply(source,new DeadPixelEffect.Parameters(0,0,0,ColorMode.MIXED),context))),"Zero damage");

        check(Arrays.equals(pixels(first),pixels(EffectPipeline.apply(source,List.of(new EffectStep<>(effect,mixed,context))))),"Composition");
        for (ColorMode mode : ColorMode.values()) {
            var all = effect.apply(source,new DeadPixelEffect.Parameters(1,0,0,mode),context);
            for (int color : pixels(all)) {
                check(switch(mode) {
                    case BLACK -> color == 0xff000000;
                    case STUCK_RGB -> color == 0xffff0000 || color == 0xff00ff00 || color == 0xff0000ff;
                    case MIXED -> color == 0xff000000 || color == 0xffff0000 || color == 0xff00ff00 || color == 0xff0000ff;
                },"Wrong palette");
            }
        }
        for (int[] size : new int[][]{{1,1},{1,20},{20,1},{3,4}}) {
            var image = new BufferedImage(size[0],size[1],BufferedImage.TYPE_INT_ARGB);
            image.setRGB(0,0,0x80818283);
            if (size[0] > 1) image.setRGB(1,0,0x00abcdef);
            var result = effect.apply(image,new DeadPixelEffect.Parameters(1,Integer.MAX_VALUE,Integer.MAX_VALUE,ColorMode.BLACK),context);
            check(result.getRGB(0,0)==0x80000000,"Alpha or count clipping");
            if (size[0] > 1) check(result.getRGB(1,0)==0x00abcdef,"Hidden RGB changed");
        }
        for (double bad : new double[]{Double.NaN,Double.POSITIVE_INFINITY,-.1,1.1}) rejects(() -> new DeadPixelEffect.Parameters(bad,0,0,ColorMode.BLACK));
        rejects(() -> new DeadPixelEffect.Parameters(.1,-1,0,ColorMode.BLACK));
        rejects(() -> new DeadPixelEffect.Parameters(.1,0,-1,ColorMode.BLACK));
        System.out.println("Dead pixel palette, persistent density/lines, exact counts, time, alpha, composition and validation passed");
    }
    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param image image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage image) { return image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth()); }
    /** Counts corresponding packed pixels that differ between two equal-length arrays.
     * @param a first reference input
     * @param b second comparison input
     * @return number of unequal entries
     */
    private static int changed(int[] a,int[] b) { int n=0; for(int i=0;i<a.length;i++) if(a[i]!=b[i]) n++; return n; }
    /** Fails the verification immediately when its condition is false.
     * @param condition assertion result
     * @param message diagnostic on failure
     */
    private static void check(boolean condition,String message) { if(!condition) throw new AssertionError(message); }
    /** Requires the supplied invalid operation to throw IllegalArgumentException.
     * @param action operation expected to fail
     */
    private static void rejects(Runnable action) { try { action.run(); } catch(IllegalArgumentException expected) { return; } throw new AssertionError("Invalid parameter accepted"); }
}
