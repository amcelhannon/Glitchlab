package org.glitchlab.review;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import org.glitchlab.api.EffectContext;
import org.glitchlab.effects.WaveDistortionEffect;
import org.glitchlab.effects.WaveDistortionEffect.Parameters;
import org.glitchlab.effects.WaveDistortionEffect.Axis;
import org.glitchlab.effects.WaveDistortionEffect.EdgeBehavior;
import org.glitchlab.internal.ProceduralRandom;

/** Independent direct-coordinate reference and temporal/ownership checks. */
public final class WaveDistortionCheck {
    /** Renderer under test. */
    private static final WaveDistortionEffect EFFECT = new WaveDistortionEffect();
    /** Fixed seed and elapsed time for repeatable comparisons. */
    private static final EffectContext CONTEXT = new EffectContext(4172, .25);
    /** Prevents construction of this static verification utility.
     */
    private WaveDistortionCheck() {}

    /** Compares retained and wrapped displacement to a direct opacity-weighted spatial reference.
     */
    public static void run() {
        var source = new BufferedImage(19, 13, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 13; y++) for (int x = 0; x < 19; x++) {
            source.setRGB(x, y, ((x*37+y*23)&255)<<24 | ((x*31+y*7)&255)<<16
                    | ((x*11+y*29)&255)<<8 | ((x*47+y*17)&255));
        }
        int[] original = pixels(source);
        int cases = 0;
        for (Axis axis : Axis.values()) for (EdgeBehavior edge : EdgeBehavior.values())
            for (double amplitude : new double[]{0,.05,.12,1})
                for (double cycles : new double[]{0,1,2.5,6}) {
                    var p = new Parameters(amplitude, cycles, .5, axis, edge);
                    var result = EFFECT.apply(source,p,CONTEXT);
                    require(result != source && result.getType() == BufferedImage.TYPE_INT_ARGB, "fresh ARGB");
                    int[] actual = pixels(result);
                    require(Arrays.equals(actual,pixels(EFFECT.apply(source,p,CONTEXT))), "repeatable");
                    require(Arrays.equals(actual,pixels(EFFECT.apply(source,p,new EffectContext(4172,2.25)))), "full cycle");
                    if (amplitude == 0) require(Arrays.equals(actual,original), "zero amplitude");
                    else for (int y=0;y<13;y++) for(int x=0;x<19;x++) {
                        int expected=reference(source,p,CONTEXT,x,y), observed=result.getRGB(x,y);
                        for (int shift=0;shift<=24;shift+=8)
                            require(Math.abs((expected>>>shift&255)-(observed>>>shift&255))<=1, "reference sample");
                    }
                    cases++;
                }
        require(Arrays.equals(original,pixels(source)), "input unchanged");
        var motion = new Parameters(.12,2,.5,Axis.BOTH,EdgeBehavior.WRAPPED);
        int[] first=pixels(EFFECT.apply(source,motion,CONTEXT));
        require(!Arrays.equals(first,pixels(EFFECT.apply(source,motion,new EffectContext(4172,.75)))), "time evolution");
        require(!Arrays.equals(first,pixels(EFFECT.apply(source,motion,new EffectContext(999,.25)))), "seed variation");
        var reverse = new Parameters(.12,2,-.5,Axis.BOTH,EdgeBehavior.WRAPPED);
        require(Arrays.equals(first,pixels(EFFECT.apply(source,reverse,new EffectContext(4172,1.75)))), "signed direction");
        var frozen = new Parameters(.12,2,0,Axis.BOTH,EdgeBehavior.WRAPPED);
        require(Arrays.equals(pixels(EFFECT.apply(source,frozen,CONTEXT)),pixels(EFFECT.apply(source,frozen,new EffectContext(4172,40)))), "frozen phase");
        for(int[] size:new int[][]{{1,1},{1,19},{19,1}}) {
            var tiny=new BufferedImage(size[0],size[1],BufferedImage.TYPE_INT_ARGB);
            for(int y=0;y<size[1];y++) for(int x=0;x<size[0];x++) tiny.setRGB(x,y,0x80705030);
            for(Axis axis:Axis.values()) for(EdgeBehavior edge:EdgeBehavior.values())
                require(Arrays.equals(pixels(tiny),pixels(EFFECT.apply(tiny,new Parameters(1,6,1,axis,edge),CONTEXT))),"constant tiny image");
        }
        for(double invalid:new double[]{-1,1.1,Double.NaN,Double.POSITIVE_INFINITY})
            rejects(()->new Parameters(invalid,2,0,Axis.BOTH,EdgeBehavior.WRAPPED));
        for(double invalid:new double[]{-1,0x1.0p52,Double.NaN,Double.POSITIVE_INFINITY})
            rejects(()->new Parameters(.1,invalid,0,Axis.BOTH,EdgeBehavior.WRAPPED));
        rejects(()->new Parameters(.1,2,Double.NaN,Axis.BOTH,EdgeBehavior.WRAPPED));
        rejects(()->EFFECT.apply(source,motion,new EffectContext(4172,0x1.0p54)));
        System.out.println("Wave distortion: "+cases+" settings, direct bilinear reference, retained/wrapped edges, phase period and direction, ownership, tiny images and validation passed");
    }

    /** Inverse-samples the displaced coordinate using a direct four-neighbor opacity-weighted reference.
     * @param source source fixture
     * @param p wave configuration
     * @param c renderer seed and elapsed time
     * @param x destination column
     * @param y destination row
     * @return expected packed ARGB pixel
     */
    private static int reference(BufferedImage source,Parameters p,EffectContext c,int x,int y) {
        int w=source.getWidth(),h=source.getHeight();
        double sx=x,sy=y;
        if(p.axis()!=Axis.VERTICAL) sx-=p.amplitudeFraction()*w*StrictMath.sin(2*Math.PI*(p.spatialCycles()*y/h+ProceduralRandom.stableRandom(c.seed(),0,0)-p.temporalFrequencyHz()*c.elapsedTimeSeconds()));
        if(p.axis()!=Axis.HORIZONTAL) sy-=p.amplitudeFraction()*h*StrictMath.sin(2*Math.PI*(p.spatialCycles()*x/w+ProceduralRandom.stableRandom(c.seed(),0,1)-p.temporalFrequencyHz()*c.elapsedTimeSeconds()));
        boolean wrap=p.edgeBehavior()==EdgeBehavior.WRAPPED;
        if(!wrap&&(sx<0||sx>w-1||sy<0||sy>h-1)) return source.getRGB(x,y);
        int ix=(int)Math.floor(sx),iy=(int)Math.floor(sy);
        double fx=sx-ix,fy=sy-iy;
        double[] sum=new double[4];
        for(int j=0;j<2;j++) for(int i=0;i<2;i++) {
            int xx=wrap?Math.floorMod(ix+i,w):Math.clamp(ix+i,0,w-1);
            int yy=wrap?Math.floorMod(iy+j,h):Math.clamp(iy+j,0,h-1);
            int pixel=source.getRGB(xx,yy);
            double weight=(i==0?1-fx:fx)*(j==0?1-fy:fy)*(pixel>>>24);
            sum[3]+=weight;
            for(int k=0;k<3;k++)sum[k]+=weight*(pixel>>>(8*k)&255);
        }
        int result=(int)Math.round(sum[3])<<24;
        if(result==0)return 0;
        for(int k=0;k<3;k++)result|=(int)Math.round(sum[k]/sum[3])<<(8*k);
        return result;
    }
    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param i image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage i) { return i.getRGB(0,0,i.getWidth(),i.getHeight(),null,0,i.getWidth()); }
    /** Fails the verification immediately when its condition is false.
     * @param test assertion result
     * @param name diagnostic identifying the case
     */
    private static void require(boolean test,String name) { if(!test)throw new AssertionError(name); }
    /** Requires the supplied invalid operation to throw IllegalArgumentException.
     * @param r operation expected to fail
     */
    private static void rejects(Runnable r) { try {r.run();throw new AssertionError("invalid accepted");}catch(IllegalArgumentException expected){/* correct rejection */} }
}
