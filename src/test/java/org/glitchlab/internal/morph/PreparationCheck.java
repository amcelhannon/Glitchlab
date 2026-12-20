package org.glitchlab.internal.morph;

import java.awt.AlphaComposite;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.SplittableRandom;
import org.glitchlab.api.morph.VoronoiMorphParameters;
import org.glitchlab.api.morph.VoronoiMorphParameters.Fit;

/** Current preparation contracts, including independent reference geometry. */
public final class PreparationCheck {
    /** Prevents construction of this static verification utility.
     */
    private PreparationCheck() { }
    /** Checks grid sizing, aspect-fit modes, preparation ownership and parameter constraints.
     */
    public static void run() {
        var random = new SplittableRandom(761);
        int[] sizes = {1, 2, 3, 7, 30, 100, 65536, Integer.MAX_VALUE};
        int grids = 0, fits = 0;
        for (int w : sizes) for (int h : sizes) for (int budget : sizes) {
            checkGrid(w, h, budget); grids++;
        }
        for (int i = 0; i < 10000; i++) {
            checkGrid(random.nextInt(1, Integer.MAX_VALUE), random.nextInt(1, Integer.MAX_VALUE), random.nextInt(1, Integer.MAX_VALUE));
            grids++;
        }
        for (int w : new int[]{1,4,9}) for (int h : new int[]{1,5,8})
            for (int tw : new int[]{1,4,9}) for (int th : new int[]{1,5,8}) {
                var source = image(w,h,random); var target = image(tw,th,random);
                int[] beforeSource = pixels(source), beforeTarget = pixels(target);
                for (Fit fit : Fit.values()) for (int budget : new int[]{1,13,100}) {
                    var prepared = PreparedImagesForMorphing.fitImagesToCellGrid(source,target,budget,fit);
                    var grid = PreparedImagesForMorphing.calculateGridDimensions(w,h,budget);
                    check(Arrays.equals(pixels(prepared.source()),pixels(referenceFit(source,grid.width(),grid.height(),Fit.STRETCH))),"source fit");
                    check(Arrays.equals(pixels(prepared.target()),pixels(referenceFit(target,grid.width(),grid.height(),fit))),"target fit");
                    check(prepared.source() != source && prepared.target() != target,"independent instances");
                    prepared.source().setRGB(0,0,0xabcdef01); prepared.target().setRGB(0,0,0xabcdef01);
                    check(Arrays.equals(pixels(source),beforeSource) && Arrays.equals(pixels(target),beforeTarget),"input isolation");
                    fits++;
                }
            }
        check(MorphLimits.validateAndCountOutputPixels(8000,4000)==32_000_000,"ceiling");
        check(MorphLimits.validateAndCountOutputPixels(1,1)==1,"one pixel");
        rejects(()->MorphLimits.validateAndCountOutputPixels(8001,4000));
        rejects(()->MorphLimits.validateAndCountOutputPixels(Long.MAX_VALUE,Long.MAX_VALUE));
        rejects(()->MorphLimits.validateAndCountOutputPixels(1,0));
        rejects(()->MorphLimits.validateAndCountOutputPixels(-1,4));
        rejects(()->PreparedImagesForMorphing.calculateGridDimensions(0,1,1));
        rejects(()->PreparedImagesForMorphing.calculateGridDimensions(1,0,1));
        rejects(()->PreparedImagesForMorphing.calculateGridDimensions(1,1,0));
        var defaults = VoronoiMorphParameters.defaults();
        check(defaults.cellBudget()==12000 && defaults.swapsPerCell()==32,"defaults");
        for (double bad : new double[]{Double.NaN,Double.NEGATIVE_INFINITY,Double.POSITIVE_INFINITY,-0.1,2.1}) {
            rejects(()->parameters(bad,1,1,1)); rejects(()->parameters(0,bad,1,1));
            rejects(()->parameters(0,1,bad,1)); rejects(()->parameters(0,1,1,bad));
        }
        rejects(()->parameters(0,0,0,0)); rejects(()->parameters(1.01,1,1,1));
        parameters(1,2,0,2); parameters(0,Double.MIN_VALUE,2,0);
        System.out.printf("Voronoi preparation: %,d grid cases; %,d image-fit cases; allocation and parameter boundaries passed%n",grids,fits);
    }
    /** Checks that chosen grid dimensions remain positive and within the cell budget.
     * @param w width in pixels
     * @param h height in pixels
     * @param budget maximum number of cells
     */
    private static void checkGrid(int w,int h,int budget) {
        var grid=PreparedImagesForMorphing.calculateGridDimensions(w,h,budget);
        check(grid.width()>=1 && grid.width()<=w && grid.height()>=1 && grid.height()<=h,"grid bounds");
        check((long)grid.width()*grid.height()<=budget,"grid area");
        if ((long)w*h<=budget) check(grid.width()==w && grid.height()==h,"native grid");
    }
    /** Builds a deterministic image fixture with the requested raster dimensions.
     * @param w width in pixels
     * @param h height in pixels
     * @param random seeded generator for reproducible fixtures
     * @return independent fixture image
     */
    private static BufferedImage image(int w,int h,SplittableRandom random) {
        var image=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<h;y++) for(int x=0;x<w;x++) image.setRGB(x,y,random.nextInt());
        image.setRGB(0,0,0x00123456); return image;
    }
    // Integer rectangle reference uses a cross-product to select the constraining axis.
    /** Constructs an independent reference image fit for the specified mode.
     * @param input image to fit
     * @param w width in pixels
     * @param h height in pixels
     * @param fit image fitting mode
     * @return independent fitted reference image
     */
    private static BufferedImage referenceFit(BufferedImage input,int w,int h,Fit fit) {
        var result=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
        int sw=input.getWidth(),sh=input.getHeight();
        if(sw==w && sh==h) {result.setRGB(0,0,w,h,pixels(input),0,w);return result;}
        int dw=w,dh=h;
        boolean widthConstrains=(long)w*sh >= (long)h*sw;
        if(fit==Fit.PAD) widthConstrains=!widthConstrains;
        if(fit!=Fit.STRETCH) {
            if(widthConstrains) dh=Math.max(1,(int)Math.round(sh*((double)w/sw)));
            else dw=Math.max(1,(int)Math.round(sw*((double)h/sh)));
        }
        var g=result.createGraphics();
        try {
            g.setComposite(AlphaComposite.Src);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(input,(w-dw)/2,(h-dh)/2,dw,dh,null);
        } finally {g.dispose();}
        return result;
    }
    /** Creates morph settings with the requested proximity and motion multipliers.
     * @param p proximity weight
     * @param a attraction multiplier
     * @param r repulsion multiplier
     * @param l alignment multiplier
     * @return resolved morph parameters
     */
    private static VoronoiMorphParameters parameters(double p,double a,double r,double l) {
        return new VoronoiMorphParameters(1,Fit.CENTER_CROP,VoronoiMorphParameters.Strategy.HYBRID,p,0,a,r,l);
    }
    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param image image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage image) {return image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth());}
    /** Fails the verification immediately when its condition is false.
     * @param ok assertion result
     * @param label diagnostic identifying the case
     */
    private static void check(boolean ok,String label) {if(!ok) throw new AssertionError(label);}
    /** Requires the supplied invalid operation to throw IllegalArgumentException.
     * @param work operation expected to fail
     */
    private static void rejects(Runnable work) {try {work.run();} catch(IllegalArgumentException expected){return;} throw new AssertionError("Expected rejection");}
}
