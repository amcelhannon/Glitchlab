package org.glitchlab.review;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import org.glitchlab.api.EffectContext;
import org.glitchlab.effects.CompressionArtifactEffect;
import org.glitchlab.effects.CompressionArtifactEffect.Mode;

/** Independent direct 2-D DCT reference and public renderer invariants. */
public final class CompressionArtifactCheck {
    /** Renderer under test. */
    private static final CompressionArtifactEffect EFFECT = new CompressionArtifactEffect();
    /** Fixed seed and elapsed time for repeatable comparisons. */
    private static final EffectContext CONTEXT = new EffectContext(4172, .25);
    /** Prevents construction of this static verification utility.
     */
    private CompressionArtifactCheck() {}

    /** Compares the simulated block transform to a direct DCT reference, including color and boundary cases.
     */
    public static void run() {
        var source = new BufferedImage(17,13,BufferedImage.TYPE_INT_ARGB);
        for (int y=0;y<13;y++) for(int x=0;x<17;x++)
            source.setRGB(x,y,((x*37+y*23)&255)<<24 | ((x*31+y*7)&255)<<16 | ((x*11+y*29)&255)<<8 | ((x*47+y*17)&255));
        int[] original = pixels(source);
        int cases=0;
        for (Mode mode : Mode.values()) for (double size : new double[]{0,.01,.23,.61,1})
            for(double severity : new double[]{0,Double.MIN_VALUE,.1,.4,1}) {
                var p = new CompressionArtifactEffect.Parameters(size,severity,mode);
                var result = EFFECT.apply(source,p,CONTEXT);
                int[] actual = pixels(result);
                require(result != source && result.getType()==BufferedImage.TYPE_INT_ARGB,"fresh ARGB");
                require(Arrays.equals(actual,pixels(EFFECT.apply(source,p,new EffectContext(8,15)))),"time/seed independent");
                if (size<=.01 || severity==0 || severity==Double.MIN_VALUE) require(Arrays.equals(actual,original),"identity");
                for(int i=0;i<actual.length;i++) {
                    require((actual[i]>>>24)==(original[i]>>>24),"alpha preserved");
                    if(original[i]>>>24==0) require(actual[i]==original[i],"hidden RGB preserved");
                }
                cases++;
            }
        require(Arrays.equals(original,pixels(source)),"input unchanged");
        var p=new CompressionArtifactEffect.Parameters(.61,.4,Mode.FULL_COLOR);
        require(!Arrays.equals(original,pixels(EFFECT.apply(source,p,CONTEXT))),"visible corruption");
        var alternate=new BufferedImage(17,13,BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<13;y++)for(int x=0;x<17;x++) {
            int v=source.getRGB(x,y); alternate.setRGB(x,y,v>>>24==0 ? v^0xffffff : v);
        }
        for(Mode mode:Mode.values()) {
            p=new CompressionArtifactEffect.Parameters(.61,.4,mode);
            int[] a=pixels(EFFECT.apply(source,p,CONTEXT)), b=pixels(EFFECT.apply(alternate,p,CONTEXT));
            for(int i=0;i<a.length;i++) if(a[i]>>>24!=0) require(a[i]==b[i],"hidden color isolation");
        }
        // A grayscale 3x3 block is sufficient to check the DCT in both modes independently.
        var gray=new BufferedImage(3,3,BufferedImage.TYPE_INT_ARGB);
        double[][] values={{20,43,180},{91,124,222},{16,215,115}};
        for(int y=0;y<3;y++)for(int x=0;x<3;x++) gray.setRGB(x,y,0xff000000|(int)values[y][x]*0x010101);
        for(double severity:new double[]{.1,.4,1}) {
            double[][] expected=reference(values,severity);
            for(Mode mode:Mode.values()) {
                var out=EFFECT.apply(gray,new CompressionArtifactEffect.Parameters(1,severity,mode),CONTEXT);
                for(int y=0;y<3;y++)for(int x=0;x<3;x++) {
                    int v=(int)Math.round(Math.clamp(expected[y][x],0,255));
                    int actual=out.getRGB(x,y);
                    for(int shift=0;shift<24;shift+=8)require(Math.abs((actual>>>shift&255)-v)<=1,"direct DCT reference");
                }
            }
        }
        coloredEdgeFixture();
        var large=new BufferedImage(97,83,BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<83;y++)for(int x=0;x<97;x++)large.setRGB(x,y,0xff000000|((x*29+y*13)&0xffffff));
        require(Arrays.equals(pixels(EFFECT.apply(large,new CompressionArtifactEffect.Parameters(1,.4,Mode.FULL_COLOR),CONTEXT)),
                pixels(EFFECT.apply(large,new CompressionArtifactEffect.Parameters(64.0/83,.4,Mode.FULL_COLOR),CONTEXT))),"block size cap");
        for(int[] size:new int[][]{{1,1},{1,17},{17,1}}) {
            var tiny=new BufferedImage(size[0],size[1],BufferedImage.TYPE_INT_ARGB);
            tiny.setRGB(0,0,0x80704020);
            require(Arrays.equals(pixels(tiny),pixels(EFFECT.apply(tiny,new CompressionArtifactEffect.Parameters(1,1,Mode.FULL_COLOR),CONTEXT))),"one-pixel axis identity");
        }
        for(double invalid:new double[]{-1,1.1,Double.NaN,Double.POSITIVE_INFINITY}) {
            rejects(()->new CompressionArtifactEffect.Parameters(invalid,.4,Mode.FULL_COLOR));
            rejects(()->new CompressionArtifactEffect.Parameters(.4,invalid,Mode.FULL_COLOR));
        }
        System.out.println("Compression artifacts: "+cases+" settings, direct DCT reference, transparent isolation, identity, partial blocks, size cap and validation passed");
    }

    /** Checks chromatic and alpha behavior at the edges of a compression block.
     */
    private static void coloredEdgeFixture() {
        // Two uniform 2x2 blocks after hidden-sample replacement and edge replication.
        // Only DC survives: quantization steps are 12 (luma) and 19.2 (chroma).
        var source = new BufferedImage(3, 2, BufferedImage.TYPE_INT_ARGB);
        int first = 0xffb4461e;
        int second = 0xff1e78d2;
        source.setRGB(0, 0, first);
        source.setRGB(1, 0, first);
        source.setRGB(0, 1, 0x00123456);
        source.setRGB(1, 1, 0x80b4461e);
        source.setRGB(2, 0, second);
        source.setRGB(2, 1, 0x401e78d2);
        var result = EFFECT.apply(source, new CompressionArtifactEffect.Parameters(1, .1, Mode.FULL_COLOR), CONTEXT);
        int[] expected = {0xffb3461e, 0xffb3461e, 0xff2576ce,
                          0x00123456, 0x80b3461e, 0x402576ce};
        require(Arrays.equals(expected, pixels(result)), "independent colored DC, edge and alpha fixture");
    }

    /** Computes the simulated transform and reconstruction using direct DCT summation.
     * @param values block component values
     * @param severity quantization severity
     * @return reconstructed component matrix
     */
    private static double[][] reference(double[][] values,double severity) {
        int n=3;
        int[][] q={{16,11,10},{12,12,14},{14,13,16}};
        double[][] coefficients=new double[n][n], out=new double[n][n];
        for(int v=0;v<n;v++)for(int u=0;u<n;u++) {
            double sum=0;
            for(int y=0;y<n;y++)for(int x=0;x<n;x++) sum+=(values[y][x]-128)*basis(v,y,n)*basis(u,x,n);
            double step=30*severity*n/8*q[v][u]; coefficients[v][u]=Math.round(sum/step)*step;
        }
        for(int y=0;y<n;y++)for(int x=0;x<n;x++) {
            double sum=128;
            for(int v=0;v<n;v++)for(int u=0;u<n;u++) sum+=coefficients[v][u]*basis(v,y,n)*basis(u,x,n);
            out[y][x]=sum;
        }
        return out;
    }
    /** Evaluates the orthonormal one-dimensional DCT basis at a frequency and sample index.
     * @param k frequency index
     * @param x spatial sample index
     * @param n number of basis samples
     * @return orthonormal basis coefficient
     */
    private static double basis(int k,int x,int n) {return Math.sqrt((k==0?1.:2.)/n)*Math.cos(Math.PI*(x+.5)*k/n);}
    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param i image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage i) {return i.getRGB(0,0,i.getWidth(),i.getHeight(),null,0,i.getWidth());}
    /** Fails the verification immediately when its condition is false.
     * @param ok assertion result
     * @param message diagnostic on failure
     */
    private static void require(boolean ok,String message) {if(!ok)throw new AssertionError(message);}
    /** Requires the supplied invalid operation to throw IllegalArgumentException.
     * @param r operation expected to fail
     */
    private static void rejects(Runnable r) {try{r.run();throw new AssertionError("invalid accepted");}catch(IllegalArgumentException expected){/* expected */}}
}
