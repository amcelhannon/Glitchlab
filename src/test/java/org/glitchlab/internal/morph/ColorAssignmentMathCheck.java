package org.glitchlab.internal.morph;

import org.glitchlab.api.morph.VoronoiMorphParameters.Strategy;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.SplittableRandom;

/** Focused feature-metric, prefix-search and small-grid assignment checks. */
public final class ColorAssignmentMathCheck {
    /** Number of successful assertions recorded during this verification. */
    private static int assertions;

    /** Prevents construction of this static verification utility.
     */
    private ColorAssignmentMathCheck() {}

    /** Checks independent Oklab features, contrast, nearest-prefix queries and small assignment cases.
     */
    public static void run() {
        assertions = 0;
        checkFeatures();
        checkContrast();
        checkPrefixSearch();
        checkSmallAssignments();
        System.out.println("ColorAssignmentMathCheck: " + assertions + " assertions passed");
    }

    /** Compares feature vectors against independently calculated color and spatial components.
     */
    private static void checkFeatures() {
        var random = new SplittableRandom(709);
        var image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        for (int i = 0; i < 1024; i++) {
            // All 256 grayscale channel codes, including the sRGB transfer breakpoint.
            int pixel = i < 256 ? 0xff000000 | i * 0x010101 : random.nextInt();
            image.setRGB(i % 32, i / 32, pixel);
        }
        for (double proximity : new double[]{0, 0.025, 0.25, 1}) {
            var features = ColorAssignment.calculateCellFeatures(image, proximity);
            for (int i = 0; i < features.length; i++) {
                int pixel = image.getRGB(i % 32, i / 32);
                double[] reference = referenceColor(pixel);
                for (int d = 0; d < 4; d++) {
                    check(Math.abs(features[i][d] - reference[d]) < 2e-15, "Oklab/opacity reference");
                }
                int other = (i + 271) % features.length;
                double dx = features[i][4] - features[other][4];
                double dy = features[i][5] - features[other][5];
                int x = i % 32 - other % 32;
                int y = i / 32 - other / 32;
                double expected = proximity * (x*x + y*y) / (32*32 + 32*32);
                check(Math.abs(dx*dx + dy*dy - expected) < 2e-15, "normalized spatial metric");
            }
        }
        var primaries = new BufferedImage(3, 1, BufferedImage.TYPE_INT_ARGB);
        primaries.setRGB(0,0,0xffff0000);
        primaries.setRGB(1,0,0xff00ff00);
        primaries.setRGB(2,0,0xff0000ff);
        double[][] expected = {{0.627955,0.224863,0.125846},
                {0.866440,-0.233888,0.179498}, {0.452014,-0.032457,-0.311528}};
        double[][] actual = ColorAssignment.calculateCellFeatures(primaries,0);
        for (int i=0;i<3;i++) for (int d=0;d<3;d++) {
            check(Math.abs(actual[i][d]-expected[i][d]) < 1e-6, "Oklab primary rounded reference");
        }
    }

    // Separate direct formula from the published coefficients, without production helpers.
    /** Converts a packed pixel to opacity-weighted Oklab reference components.
     * @param pixel packed ARGB pixel
     * @return reference color feature vector
     */
    private static double[] referenceColor(int pixel) {
        double r = linear((pixel >>> 16) & 255);
        double g = linear((pixel >>> 8) & 255);
        double b = linear(pixel & 255);
        double l = Math.cbrt(.4122214708*r + .5363325363*g + .0514459929*b);
        double m = Math.cbrt(.2119034982*r + .6806995451*g + .1073969566*b);
        double s = Math.cbrt(.0883024619*r + .2817188376*g + .6299787005*b);
        double alpha = (pixel >>> 24) / 255.0;
        return new double[]{alpha*(.2104542553*l + .7936177850*m - .0040720468*s),
                alpha*(1.9779984951*l - 2.4285922050*m + .4505937099*s),
                alpha*(.0259040371*l + .7827717662*m - .8086757660*s),alpha};
    }

    /** Converts an encoded 8-bit sRGB channel to linear light by the reference transfer curve.
     * @param channel encoded 8-bit color channel
     * @return linear-light fraction
     */
    private static double linear(int channel) {
        double x = channel / 255.0;
        return x <= .04045 ? x / 12.92 : Math.pow((x+.055)/1.055,2.4);
    }

    /** Checks local contrast using explicit neighborhood fixtures.
     */
    private static void checkContrast() {
        double[][] features = new double[4][6];
        features[1][0] = 1;
        features[3][0] = 1;
        // A 4x1 row: neighbors at offsets one and three, no border wrapping.
        double[] contrast = ColorAssignment.calculateLocalContrast(features, 4, 1);
        for (double value : contrast) check(value == 1, "alternating row contrast");
        for (double value : ColorAssignment.calculateLocalContrast(new double[4][6],4,1)) {
            check(value == 0, "flat contrast");
        }
        check(ColorAssignment.calculateLocalContrast(new double[1][6],1,1)[0] == 0,
                "no neighbors");
    }

    /** Compares nearest-neighbor queries over selected feature prefixes with exhaustive search.
     */
    private static void checkPrefixSearch() {
        var random = new SplittableRandom(812);
        for (int dimensions : new int[]{4,6}) {
            for (int trial = 0; trial < 8; trial++) {
                double[][] points = new double[128][6];
                for (double[] point : points) for (int d=0;d<6;d++) {
                    point[d] = trial == 0 && d < 4 ? 0 : random.nextInt(6);
                }
                var tree = new ColorAssignment.NearestNeighborTree(points, dimensions);
                boolean[] live = new boolean[points.length];
                Arrays.fill(live, true);
                for (int remaining = points.length; remaining > 0; remaining--) {
                    double[] query = new double[6];
                    for (int d=0;d<6;d++) query[d] = random.nextDouble(-1,7);
                    int nearest = tree.findNearestIndex(query);
                    check(live[nearest], "active nearest");
                    double minimum = Double.POSITIVE_INFINITY;
                    for (int i=0;i<points.length;i++) if (live[i]) {
                        minimum = Math.min(minimum, squared(points[i],query,dimensions));
                    }
                    check(squared(points[nearest],query,dimensions) == minimum, "prefix brute force");
                    tree.deactivatePoint(nearest);
                    live[nearest] = false;
                }
                try { tree.findNearestIndex(new double[6]); throw new AssertionError("empty tree"); }
                catch (IllegalStateException expected) { assertions++; }
            }
        }
    }

    /** Calculates squared distance over the requested leading feature dimensions.
     * @param a first reference input
     * @param b second comparison input
     * @param dimensions number of leading feature dimensions
     * @return squared distance over the selected dimensions
     */
    private static double squared(double[] a,double[] b,int dimensions) {
        double sum=0;
        for(int d=0;d<dimensions;d++) { double delta=a[d]-b[d]; sum+=delta*delta; }
        return sum;
    }

    /** Checks assignments for small deterministic point and color fixtures.
     */
    private static void checkSmallAssignments() {
        var random = new SplittableRandom(430);
        for (int[] shape : new int[][]{{1,1},{1,17},{17,1},{5,7}}) {
            var source = new BufferedImage(shape[0],shape[1],BufferedImage.TYPE_INT_ARGB);
            var target = new BufferedImage(shape[0],shape[1],BufferedImage.TYPE_INT_ARGB);
            int n=shape[0]*shape[1];
            for(int i=0;i<n;i++) {
                source.setRGB(i%shape[0],i/shape[0],random.nextInt() & 0x00ffffff);
                target.setRGB(i%shape[0],i/shape[0],random.nextInt());
            }
            for(var strategy : Strategy.values()) for(double proximity : new double[]{0,1}) {
                int[] mapping=ColorAssignment.assignSourceCellsToTargets(source,target,strategy,52,proximity,3);
                check(Arrays.equals(mapping,ColorAssignment.assignSourceCellsToTargets(source,target,strategy,52,proximity,3)),"replay");
                Arrays.sort(mapping);
                for(int i=0;i<n;i++) check(mapping[i]==i,"small-grid permutation");
            }
        }
    }

    /** Fails the verification immediately when its condition is false.
     * @param condition assertion result
     * @param label diagnostic identifying the case
     */
    private static void check(boolean condition,String label) {
        if(!condition) throw new AssertionError(label);
        assertions++;
    }
}
