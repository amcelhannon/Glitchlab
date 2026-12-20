package org.glitchlab.review;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Comparator;
import org.glitchlab.api.EffectContext;
import org.glitchlab.effects.PixelSortEffect;
import org.glitchlab.effects.PixelSortEffect.*;

/** Independent reference sorting and preservation checks. */
public final class PixelSortCheck {
    /** Prevents construction of this static verification utility.
     */
    private PixelSortCheck() {}

    /** Checks sorting and stable run behavior against an independent reference while preserving pixel values.
     */
    public static void run() {
        var effect = new PixelSortEffect();
        var input = new BufferedImage(37, 23, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < input.getHeight(); y++) for (int x = 0; x < input.getWidth(); x++) {
            int a = (x + y * 3) % 11 == 0 ? 0 : 30 + (x * 17 + y * 11) % 226;
            input.setRGB(x,y,a << 24 | ((x*31+y*7)&255)<<16 | ((x*11+y*23)&255)<<8 | ((x*3+y*47)&255));
        }
        int[] original = pixels(input);
        var context = new EffectContext(4172, 1.25);
        for (var axis : Axis.values()) for (var metric : Metric.values()) for (var order : Order.values()) {
            for (double cap : new double[]{0,.1,.4,1}) {
                var p = new PixelSortEffect.Parameters(axis,metric,order,.15,.85,cap,1, 1);
                var actual = effect.apply(input,p,context);
                require(actual != input && Arrays.equals(pixels(actual), reference(input,p)), "reference agreement");
                require(Arrays.equals(sorted(original),sorted(pixels(actual))), "ARGB multiset");
            }
            var p = new PixelSortEffect.Parameters(axis,metric,order,0,1,.4,.65, 1);
            var a = effect.apply(input,p,context);
            require(Arrays.equals(pixels(a),pixels(effect.apply(input,p,new EffectContext(4172,999)))), "time independence");
            require(Arrays.equals(sorted(original),sorted(pixels(a))), "partial coverage conservation");
            require(!Arrays.equals(pixels(a),pixels(effect.apply(input,p,new EffectContext(921,1.25)))), "seed selection");
            int[] actual = pixels(a);
            for (int i=0;i<original.length;i++) if ((original[i]>>>24)==0) require(actual[i]==original[i], "transparent barrier");
            var zero = new PixelSortEffect.Parameters(axis,metric,order,0,1,1,0, 1);
            require(Arrays.equals(original,pixels(effect.apply(input,zero,context))), "zero coverage");
            for(int[] size:new int[][]{{1,1},{1,200},{200,1}}) {
                var tiny=new BufferedImage(size[0],size[1],BufferedImage.TYPE_INT_ARGB);
                require(Arrays.equals(pixels(tiny),pixels(effect.apply(tiny,p,context))), "tiny transparent image");
            }
        }
        var ties = new BufferedImage(4,1,BufferedImage.TYPE_INT_ARGB);
        int[] values = {0x11222222,0xff777777,0x55222222,0xff000000};
        ties.setRGB(0,0,4,1,values,0,4);
        for (var order : Order.values()) {
            var p = new PixelSortEffect.Parameters(Axis.HORIZONTAL,Metric.LUMA,order,0,1,1,1, 1);
            require(Arrays.equals(pixels(effect.apply(ties,p,context)),reference(ties,p)), "stable ties");
        }
        require(Arrays.equals(original,pixels(input)), "source unchanged");
        for(double v:new double[]{-1,1.01,Double.NaN,Double.POSITIVE_INFINITY}) {
            rejects(()->new PixelSortEffect.Parameters(Axis.HORIZONTAL,Metric.HUE,Order.ASCENDING,v,1,1,1, 1));
            rejects(()->new PixelSortEffect.Parameters(Axis.HORIZONTAL,Metric.HUE,Order.ASCENDING,0,v,1,1, 1));
            rejects(()->new PixelSortEffect.Parameters(Axis.HORIZONTAL,Metric.HUE,Order.ASCENDING,0,1,v,1, 1));
            rejects(()->new PixelSortEffect.Parameters(Axis.HORIZONTAL,Metric.HUE,Order.ASCENDING,0,1,1,v, 1));
        }
        rejects(()->new PixelSortEffect.Parameters(Axis.HORIZONTAL,Metric.HUE,Order.ASCENDING,.9,.1,1,1, 1));
        System.out.println("Pixel sort: eight mode combinations, stable reference, ARGB conservation, coverage, seed, time independence, ownership and validation passed");
    }

    /** Constructs the reference sorted runs with an independent pixel-array implementation.
     * @param image image under test
     * @param p sorting configuration
     * @return expected sorted pixel array
     */
    private static int[] reference(BufferedImage image, PixelSortEffect.Parameters p) {
        int w=image.getWidth(), h=image.getHeight();
        int[] result=pixels(image);
        boolean vertical=p.axis()==Axis.VERTICAL;
        int axis=vertical?h:w, lines=vertical?w:h, limit=(int)Math.round(axis*p.maxRunFraction());
        if(limit<2)return result;
        Comparator<Integer> comparator=Comparator.comparingDouble(c->p.metric()==Metric.HUE
                ?Color.RGBtoHSB(c>>>16&255,c>>>8&255,c&255,null)[0]:brightness(c));
        if(p.order()==Order.DESCENDING)comparator=comparator.reversed();
        for(int line=0;line<lines;line++) {
            int start=0;
            while(start<axis) {
                int end=start;
                while(end<axis && end-start<limit) {
                    int c=image.getRGB(vertical?line:end,vertical?end:line);
                    if((c>>>24)==0 || brightness(c)<p.minimumLuma() || brightness(c)>p.maximumLuma())break;
                    end++;
                }
                if(end==start){start++;continue;}
                Integer[] run=new Integer[end-start];
                for(int i=start;i<end;i++)run[i-start]=image.getRGB(vertical?line:i,vertical?i:line);
                Arrays.sort(run,comparator);
                for(int i=start;i<end;i++)result[vertical?i*w+line:line*w+i]=run[i-start];
                start=end;
            }
        }
        return result;
    }
    /** Calculates normalized encoded luma directly from packed RGB channels.
     * @param c packed ARGB pixel
     * @return normalized encoded luma
     */
    private static double brightness(int c){return (299*(c>>>16&255)+587*(c>>>8&255)+114*(c&255))/255000.0;}
    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param i image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage i){return i.getRGB(0,0,i.getWidth(),i.getHeight(),null,0,i.getWidth());}
    /** Sorts a copy for a permutation comparison without mutating the original.
     * @param a first reference input
     * @return sorted copy of the input array
     */
    private static int[] sorted(int[] a){int[] copy=a.clone();Arrays.sort(copy);return copy;}
    /** Fails the verification immediately when its condition is false.
     * @param test assertion result
     * @param message diagnostic on failure
     */
    private static void require(boolean test,String message){if(!test)throw new AssertionError(message);}
    /** Requires the supplied invalid operation to throw IllegalArgumentException.
     * @param action operation expected to fail
     */
    private static void rejects(Runnable action){try{action.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("Invalid parameter accepted");}
}
