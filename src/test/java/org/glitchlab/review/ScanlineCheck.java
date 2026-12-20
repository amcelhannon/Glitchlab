package org.glitchlab.review;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.EffectStep;
import org.glitchlab.effects.ScanLineEffect;
import java.awt.image.BufferedImage;
import java.util.Arrays;

/** Analytical and ownership checks for the production renderer. */
public final class ScanlineCheck {
    /** Prevents construction of this static verification utility. */
    private ScanlineCheck() { }
    /** Scanline renderer under test. */
    private static final ScanLineEffect B = new ScanLineEffect();
    /** Fixed seed and elapsed time for repeatable comparisons. */
    private static final EffectContext CONTEXT = new EffectContext(4172, .4);

    /** Runs the scanline verification as a standalone command.
     * @param args unused command-line arguments
     */
    public static void main(String[] args) { run(); }

    /** Checks row coverage, darkness accumulation, transitions and deterministic rendering.
     */
    public static void run() {
        BufferedImage white = white(1, 10);
        // 3.333 px spacing, main interval [0, 1.6667), hence darkness 100, 67, 0.
        BufferedImage fractional = render(white, 3, .5, 0, 1, false, false);
        check(darkness(fractional, 0) == 100 && darkness(fractional, 1) == 67
                && darkness(fractional, 2) == 0, "fractional thickness");
        BufferedImage full = render(white, 3, 1, 0, 1, false, true);
        for (int y = 0; y < 10; y++) check(darkness(full, y) == 100, "full thickness seam");
        // Region [0.5, 2.5) selects rows by pixel-center membership, not fractional coverage.
        BufferedImage clipped = render(white, 1, 1, .05, .25, false, false);
        check(darkness(clipped, 0) == 100 && darkness(clipped, 1) == 100
                && darkness(clipped, 2) == 0 && darkness(clipped, 3) == 0, "pixel-center region clipping");
        BufferedImage shoulder = render(white(1, 8), 2, .75, 0, 1, false, true);
        check(darkness(shoulder, 3) == 30, "overlapping shoulders must not double");
        BufferedImage source = white(5, 396);
        source.setRGB(0, 100, 0x117f7f7f);
        int[] original = pixels(source);
        BufferedImage fixed = render(source, 120, .65, 0, 1, true, true);
        BufferedImage window = render(source, 120, .65, .2, .8, true, true);
        for (int y = 80; y < 316; y++) check(fixed.getRGB(0, y) == window.getRGB(0, y), "lattice shifted");
        for (int y = 0; y < 396; y++) check((source.getRGB(0, y) >>> 24) == (window.getRGB(0, y) >>> 24), "alpha changed");
        check(Arrays.equals(original, pixels(source)), "input changed");
        check(window.getRaster().getDataBuffer() != source.getRaster().getDataBuffer(), "shared data");
        B.apply(source, new ScanLineEffect.Parameters(120,.65,100/255.0,true,true), new EffectContext(4172, 100));
        check(Arrays.equals(pixels(fixed), pixels(render(source,120,.65,0,1,true,true))), "out of order replay");
        check(Arrays.equals(original, pixels(B.apply(source,new ScanLineEffect.Parameters(120,.65,0,true,true),CONTEXT))), "zero alpha");
        check(Arrays.equals(original, pixels(render(source,120,0,0,1,true,true))), "zero thickness");
        check(Arrays.equals(original, pixels(render(source,120,.65,.5,.5,true,true))), "empty region");
        for (int[] size : new int[][]{{1,1},{1,99},{99,1}}) render(white(size[0],size[1]),Integer.MAX_VALUE,1,0,1,true,true);
        System.out.println("Production scanline checks passed: coverage, clipping, overlap, lattice, alpha, ownership, replay, extremes.");
    }

    /** Renders the white or supplied fixture using the requested scanline and transition settings.
     * @param image image under test
     * @param lines nominal number of scanlines
     * @param thickness scanline thickness fraction
     * @param start normalized upper region edge
     * @param end normalized lower region edge
     * @param randomize whether darkness varies by line
     * @param transitions whether transition rows are enabled
     * @return rendered scanline image
     */
    private static BufferedImage render(BufferedImage image, int lines, double thickness, double start, double end,
                                        boolean randomize, boolean transitions) {
        return new EffectStep<>(B, new ScanLineEffect.Parameters(lines, thickness, 100/255.0, randomize, transitions),
                CONTEXT, new EffectRegion(0, start, 1, end)).apply(image);
    }
    /** Creates an opaque white fixture for measuring scanline darkness.
     * @param w width in pixels
     * @param h height in pixels
     * @return opaque white image
     */
    private static BufferedImage white(int w, int h) {
        BufferedImage image = new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
        for (int y=0;y<h;y++) for(int x=0;x<w;x++) image.setRGB(x,y,0xffffffff);
        return image;
    }
    /** Measures darkness at the first column of the specified row relative to white.
     * @param image image under test
     * @param y destination row
     * @return difference from full channel brightness
     */
    private static int darkness(BufferedImage image, int y) { return 255 - (image.getRGB(0,y)&255); }
    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param image image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage image) { return image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth()); }
    /** Fails the verification immediately when its condition is false.
     * @param condition assertion result
     * @param message diagnostic on failure
     */
    private static void check(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
