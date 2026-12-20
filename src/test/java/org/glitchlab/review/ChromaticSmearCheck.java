package org.glitchlab.review;

import org.glitchlab.api.EffectContext;
import org.glitchlab.effects.ChromaticSmearEffect;
import org.glitchlab.effects.ChromaticSmearEffect.Direction;
import org.glitchlab.internal.ProceduralRandom;
import java.awt.image.BufferedImage;
import java.util.Arrays;

/** Checks the optimized kernel against an independent direct convolution. */
public final class ChromaticSmearCheck {
    /** Prevents construction of this static verification utility.
     */
    private ChromaticSmearCheck() {}

    /** Compares every rendered pixel to direct convolution across directions and radii, including transparency and luma.
     */
    public static void run() {
        var effect = new ChromaticSmearEffect();
        var source = new BufferedImage(19, 13, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 13; y++) for (int x = 0; x < 19; x++)
            source.setRGB(x,y, ((x*19+y*11)&255)<<24 | ((x*53+y*17)&255)<<16 | ((x*7+y*31)&255)<<8 | ((x*27+y*3)&255));
        int[] original = pixels(source);
        var time = new EffectContext(4172,1.25);
        for (var direction : Direction.values()) {
            for (double length : new double[]{.00001,.08,.63,1}) {
                var settings = new ChromaticSmearEffect.Parameters(length,.85,direction);
                var result = effect.apply(source,settings,time);
                for(int y=0;y<13;y++) for(int x=0;x<19;x++) {
                    int actual=result.getRGB(x,y), expected=reference(source,x,y,settings,time);
                    require((actual>>>24)==(expected>>>24),"alpha");
                    for(int shift=0;shift<24;shift+=8)
                        require(Math.abs(((actual>>>shift)&255)-((expected>>>shift)&255))<=1,"direct kernel agreement");
                    require(Math.abs(luma(actual)-luma(source.getRGB(x,y)))<=.5000001,"luma preservation");
                }
                require(Arrays.equals(pixels(result),pixels(effect.apply(source,settings,time))),"deterministic replay");
            }
            var settings = new ChromaticSmearEffect.Parameters(.65,1,direction);
            require(!Arrays.equals(pixels(effect.apply(source,settings,time)),pixels(effect.apply(source,settings,new EffectContext(4172,2.25)))),"temporal evolution");
            for(var zero:new ChromaticSmearEffect.Parameters[]{new ChromaticSmearEffect.Parameters(0,1,direction),new ChromaticSmearEffect.Parameters(1,0,direction)}) {
                var copy=effect.apply(source,zero,time);
                require(copy!=source && Arrays.equals(original,pixels(copy)),"zero identity and ownership");
            }
            for(int[] size:new int[][]{{1,1},{1,200},{200,1}}) {
                var tiny=new BufferedImage(size[0],size[1],BufferedImage.TYPE_INT_ARGB);
                require(Arrays.equals(pixels(tiny),pixels(effect.apply(tiny,settings,time))),"transparent extremes");
            }
        }
        require(Arrays.equals(original,pixels(source)),"input unchanged");
        var gray=new BufferedImage(20,20,BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<20;y++)for(int x=0;x<20;x++)gray.setRGB(x,y,0xff000000 | (x*11+y)*0x010101);
        require(Arrays.equals(pixels(gray),pixels(effect.apply(gray,new ChromaticSmearEffect.Parameters(1,1,Direction.BIDIRECTIONAL),time))),"gray unchanged");
        for(double v:new double[]{-1,1.01,Double.NaN,Double.POSITIVE_INFINITY}) {
            rejects(()->new ChromaticSmearEffect.Parameters(v,.5,Direction.RIGHT));
            rejects(()->new ChromaticSmearEffect.Parameters(.1,v,Direction.RIGHT));
        }
        verifyLongLines(effect, time);
        System.out.println("Chromatic smear: five directions, direct convolution agreement, luma, alpha, replay, temporal variation, ownership and validation passed");
    }

    /** Compares long-line prefix subtraction with direct summation, including small radii near the far end.
     * @param effect renderer under test
     * @param time deterministic renderer context
     */
    private static void verifyLongLines(ChromaticSmearEffect effect, EffectContext time) {
        int length = 131_072;
        var source = new BufferedImage(length, 1, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < length; x++) {
            int alpha = x % 17 == 0 ? 1 : (x * 19) & 255;
            source.setRGB(x, 0, alpha << 24 | ((x * 53) & 255) << 16 | ((x * 7) & 255) << 8 | ((x * 27) & 255));
        }
        for (var direction : new Direction[]{Direction.RIGHT, Direction.LEFT, Direction.BIDIRECTIONAL}) {
            for (double radiusFraction : new double[]{.000013, .001, .75}) {
                var parameters = new ChromaticSmearEffect.Parameters(radiusFraction, .85, direction);
                var rendered = effect.apply(source, parameters, time);
                for (int x : new int[]{0, 1, 17, length / 2, length - 18, length - 2, length - 1}) {
                    int actual = rendered.getRGB(x, 0), expected = reference(source, x, 0, parameters, time);
                    require((actual >>> 24) == (expected >>> 24), "long line alpha");
                    for (int shift = 0; shift < 24; shift += 8) {
                        require(Math.abs(((actual >>> shift) & 255) - ((expected >>> shift) & 255)) <= 1,
                                "long line direct kernel agreement at " + x + ", " + direction + ", " + radiusFraction);
                    }
                }
            }
        }
        System.out.println("Chromatic smear: 131072-pixel lines, 63 sampled direct reference comparisons passed");
    }

    /** Computes an independent direct-convolution reference for one destination pixel.
     * @param source source fixture
     * @param x destination column
     * @param y destination row
     * @param p smear configuration
     * @param t renderer seed and elapsed time
     * @return expected packed ARGB pixel
     */
    private static int reference(BufferedImage source,int x,int y,ChromaticSmearEffect.Parameters p,EffectContext t) {
        int original=source.getRGB(x,y);
        if((original>>>24)==0)return original;
        int dx=switch(p.direction()){case RIGHT,BIDIRECTIONAL->1;case LEFT->-1;default->0;};
        int dy=switch(p.direction()){case DOWN->1;case UP->-1;default->0;};
        double radius=p.lengthFraction()*(dx==0?source.getHeight():source.getWidth())*(.8+.2*ProceduralRandom.smoothRandom(t.seed(),0,0,t.elapsedTimeSeconds(),2));
        int low=(int)Math.floor(radius),high=(int)Math.ceil(radius);
        double[] a=mean(source,x,y,dx,dy,low,p.direction()==Direction.BIDIRECTIONAL);
        double[] b=mean(source,x,y,dx,dy,high,p.direction()==Direction.BIDIRECTIONAL);
        double lum=luma(original),f=radius-low;
        double r=(1-p.strength())*(((original>>>16)&255)-lum)+p.strength()*(a[0]+f*(b[0]-a[0]));
        double blue=(1-p.strength())*((original&255)-lum)+p.strength()*(a[1]+f*(b[1]-a[1]));
        double g=-(.299*r+.114*blue)/.587;
        double scale=1;
        for(double c:new double[]{r,g,blue})if(c!=0)scale=Math.min(scale,c>0?(255-lum)/c:-lum/c);
        return (original&0xff000000)|((int)Math.round(lum+scale*r)<<16)|((int)Math.round(lum+scale*g)<<8)|(int)Math.round(lum+scale*blue);
    }
    /** Computes opacity- and distance-weighted red and blue chroma by direct summation over a clamped trail.
     * @param source source fixture
     * @param x destination column
     * @param y destination row
     * @param dx horizontal trail direction
     * @param dy vertical trail direction
     * @param radius integer trail radius
     * @param both whether to sample both directions
     * @return red and blue chroma differences
     */
    private static double[] mean(BufferedImage source,int x,int y,int dx,int dy,int radius,boolean both) {
        double r=0,b=0,total=0;
        for(int k=both?-radius:0;k<=radius;k++) {
            int p=source.getRGB(Math.clamp(x-k*dx,0,source.getWidth()-1),Math.clamp(y-k*dy,0,source.getHeight()-1));
            double weight=(p>>>24)/255.0*(radius==0?1:1-.85*Math.abs(k)/radius);
            double l=luma(p);r+=weight*(((p>>>16)&255)-l);b+=weight*((p&255)-l);total+=weight;
        }
        return new double[]{r/total,b/total};
    }
    /** Calculates encoded BT.601-style luma independently of the shared production helper.
     * @param p parameters or packed input pixel
     * @return encoded luma on the 0–255 scale
     */
    private static double luma(int p){return .299*((p>>>16)&255)+.587*((p>>>8)&255)+.114*(p&255);}
    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param image image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage image){return image.getRGB(0,0,image.getWidth(),image.getHeight(),null,0,image.getWidth());}
    /** Fails the verification immediately when its condition is false.
     * @param value assertion result
     * @param message diagnostic on failure
     */
    private static void require(boolean value,String message){if(!value)throw new AssertionError(message);}
    /** Requires the supplied invalid operation to throw IllegalArgumentException.
     * @param action operation expected to fail
     */
    private static void rejects(Runnable action){try{action.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("Invalid parameters accepted");}
}
