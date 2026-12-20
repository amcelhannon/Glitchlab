package org.glitchlab.internal.morph;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.SplittableRandom;

/** Reference raster comparisons and trajectory ownership/endpoint invariants. */
public final class MotionCheck {
    /** Prevents construction of this static verification utility.
     */
    private MotionCheck() { }

    /** Checks prepared trajectories, source and target endpoints, replay and arbitrary-site nearest rasterization.
     */
    public static void run() {
        check(ColorAssignment.MIN_PROXIMITY == 0 && ColorAssignment.PREFERRED_PROXIMITY == .025
                && ColorAssignment.MAX_PROXIMITY == .25, "approved proximity");
        var random = new SplittableRandom(111);
        verifyTrajectories(random);
        verifyArbitrarySites(random);
        verifyRasterBoundaries();
        expectRejected(() -> MorphTrajectory.simulateMorphTrajectory(2, 1, new int[]{0, 0}, 30,
                new MorphTrajectory.MotionMultipliers(1, 1, 1)));
        expectRejected(() -> MorphTrajectory.simulateMorphTrajectory(10000, 10000, new int[0], 120,
                new MorphTrajectory.MotionMultipliers(1, 1, 1)));
        expectRejected(() -> new MorphTrajectory.MotionMultipliers(Double.NaN, 1, 1));
        System.out.println("Voronoi motion: deterministic samples, exact endpoints, bounds, ownership, ARGB and exhaustive raster comparisons passed.");
    }

    /** Checks simulated position samples, endpoints and replay across seeded assignments.
     * @param random seeded generator for reproducible fixtures
     */
    private static void verifyTrajectories(SplittableRandom random) {
        for (int[] dimensions : new int[][]{{1, 1}, {1, 7}, {7, 1}, {9, 6}, {3, 11}}) {
            int width = dimensions[0];
            int height = dimensions[1];
            int cells = width * height;
            int[] assignment = new int[cells];
            int[] colors = new int[cells];
            for (int i = 0; i < cells; i++) {
                assignment[i] = i;
                colors[i] = random.nextInt();
            }
            for (int i = cells - 1; i > 0; i--) {
                int j = random.nextInt(i + 1);
                int previous = assignment[i];
                assignment[i] = assignment[j];
                assignment[j] = previous;
            }
            for (var controls : new MorphTrajectory.MotionMultipliers[]{
                    new MorphTrajectory.MotionMultipliers(1, 0, 0),
                    new MorphTrajectory.MotionMultipliers(1, .75, .6),
                    new MorphTrajectory.MotionMultipliers(.5, 2, 2)}) {
                verifyPlayback(width, height, assignment, colors, controls);
            }
        }
    }

    /** Checks render playback for a supplied assignment and motion configuration.
     * @param width width in pixels
     * @param height height in pixels
     * @param assignment target-to-source assignment indices
     * @param colors source cell colors
     * @param controls motion force multipliers
     */
    private static void verifyPlayback(int width, int height, int[] assignment, int[] colors,
                                       MorphTrajectory.MotionMultipliers controls) {
        var plan = MorphTrajectory.simulateMorphTrajectory(width, height, assignment, 60, controls);
        var replay = MorphTrajectory.simulateMorphTrajectory(width, height, assignment, 60, controls);
        for (double progress : new double[]{1, .41, 0, .5, .02, .99, .41}) {
            float[][] positions = plan.interpolatePositionsAtProgress(progress);
            float[][] repeated = replay.interpolatePositionsAtProgress(progress);
            float[] x = positions[0];
            float[] y = positions[1];
            check(Arrays.equals(x, repeated[0]) && Arrays.equals(y, repeated[1]), "random-access replay");
            for (int i = 0; i < assignment.length; i++) {
                check(Float.isFinite(x[i]) && Float.isFinite(y[i])
                        && x[i] >= 0 && x[i] < width && y[i] >= 0 && y[i] < height, "bounded positions");
            }
            for (int scale : new int[]{1, 2, 3}) {
                var raster = VoronoiRaster.renderToDimensions(width, height, width * scale, height * scale, colors, x, y);
                compare(raster, scale, colors, x, y);
                if (progress == 0 || progress == 1) {
                    verifyEndpoint(raster, width, scale, colors, assignment, progress == 0);
                }
            }
            x[0] = -123;
            check(plan.interpolatePositionsAtProgress(progress)[0][0] >= 0, "defensive samples");
        }
    }

    /** Checks exact endpoint colors against the source-to-target permutation.
     * @param raster rendered nearest-site image
     * @param gridWidth number of cell columns
     * @param scale integer raster scale
     * @param colors source cell colors
     * @param assignment target-to-source assignment indices
     * @param start whether to check the initial endpoint
     */
    private static void verifyEndpoint(BufferedImage raster, int gridWidth, int scale,
                                       int[] colors, int[] assignment, boolean start) {
        check(raster.getWidth() == gridWidth * scale
                && raster.getHeight() == assignment.length / gridWidth * scale, "scaled dimensions");
        for (int y = 0; y < raster.getHeight(); y++) {
            for (int x = 0; x < raster.getWidth(); x++) {
                int cell = y / scale * gridWidth + x / scale;
                int expected = colors[start ? cell : assignment[cell]];
                check(raster.getRGB(x, y) == expected, "exact scaled endpoint");
            }
        }
    }

    /** Compares rasterization for arbitrary moving sites to exhaustive nearest-site queries.
     * @param random seeded generator for reproducible fixtures
     */
    private static void verifyArbitrarySites(SplittableRandom random) {
        int width = 11;
        int height = 8;
        int cells = width * height;
        for (int run = 0; run < 30; run++) {
            float[] x = new float[cells];
            float[] y = new float[cells];
            int[] colors = new int[cells];
            for (int i = 0; i < cells; i++) {
                colors[i] = i;
                x[i] = (float) random.nextDouble(width);
                y[i] = (float) random.nextDouble(height);
                if (run % 3 == 0) {
                    x[i] = .5f;
                    y[i] = .5f;
                }
            }
            x[1] = x[0];
            y[1] = y[0];
            compare(VoronoiRaster.renderToDimensions(width, height, width * 3, height * 3, colors, x, y), 3, colors, x, y);
        }
    }

    /** Exercises clipped bucket perimeters, cross-bucket ties and pre-allocation rejection. */
    private static void verifyRasterBoundaries() {
        int[] tieColors = {0x00123456, 0xFFABCDEF, 0xFF000001};
        float[] tieX = {2, 1, 0};
        float[] tieY = {.5f, .5f, .5f};
        var tied = VoronoiRaster.renderToDimensions(3, 1, 3, 1, tieColors, tieX, tieY);
        check(tied.getRGB(1, 0) == tieColors[0], "unvisited-boundary tie prefers lower index");
        compare(tied, 1, tieColors, tieX, tieY);
        var independent = VoronoiRaster.renderToDimensions(3, 1, 3, 1, tieColors, tieX, tieY);
        tied.setRGB(1, 0, 0);
        check(independent.getRGB(1, 0) == tieColors[0], "independent raster ownership");
        for (int[] dimensions : new int[][]{{1, 80}, {80, 1}, {2, 73}, {73, 2}, {17, 19}}) {
            int width = dimensions[0], height = dimensions[1];
            int count = width * height;
            float[] x = new float[count], y = new float[count];
            int[] colors = new int[count];
            for (int i = 0; i < count; i++) {
                colors[i] = i | 0xFF000000;
                // Concentrate all sites at one corner, then move one to the opposite edge.
                x[i] = 0;
                y[i] = 0;
            }
            for (int corner = 0; corner < 2; corner++) {
                if (corner == 1) {
                    x[count - 1] = Math.nextDown((float) width);
                    y[count - 1] = Math.nextDown((float) height);
                }
                for (int scale : new int[]{1, 3, 5}) {
                    compare(VoronoiRaster.renderToDimensions(width, height, width * scale, height * scale, colors, x, y), scale, colors, x, y);
                }
            }
        }
        int[] oneColor = {0xFF000000};
        float[] center = {.5f};
        expectRejected(() -> VoronoiRaster.renderToDimensions(Integer.MAX_VALUE, Integer.MAX_VALUE,
                Integer.MAX_VALUE, Integer.MAX_VALUE, oneColor, center, center));
        expectRejected(() -> VoronoiRaster.renderToDimensions(1, 1, 5657, 5657, oneColor, center, center));
        expectRejected(() -> VoronoiRaster.renderToDimensions(1, 1, 0, 0, oneColor, center, center));
        expectRejected(() -> VoronoiRaster.renderToDimensions(2, 1, 2, 1, oneColor, center, center));
        for (float invalid : new float[]{Float.NaN, Float.POSITIVE_INFINITY, -.01f, 1f}) {
            expectRejected(() -> VoronoiRaster.renderToDimensions(1, 1, 1, 1, oneColor, new float[]{invalid}, center));
            expectRejected(() -> VoronoiRaster.renderToDimensions(1, 1, 1, 1, oneColor, center, new float[]{invalid}));
        }
        System.out.println("Voronoi raster boundaries: cross-bucket tie, independent output, 30 clustered rasters and 12 invalid inputs passed.");
    }

    /** Compares every raster pixel with exhaustive nearest-site selection.
     * @param raster rendered nearest-site image
     * @param scale integer raster scale
     * @param colors source cell colors
     * @param x site x coordinates
     * @param y site y coordinates
     */
    private static void compare(BufferedImage raster, int scale, int[] colors, float[] x, float[] y) {
        for (int row = 0; row < raster.getHeight(); row++) {
            for (int column = 0; column < raster.getWidth(); column++) {
                double queryX = (column + .5) / scale;
                double queryY = (row + .5) / scale;
                double bestDistance = Double.POSITIVE_INFINITY;
                int nearest = -1;
                for (int i = 0; i < x.length; i++) {
                    double dx = queryX - x[i];
                    double dy = queryY - y[i];
                    double distance = dx * dx + dy * dy;
                    if (distance < bestDistance) {
                        bestDistance = distance;
                        nearest = i;
                    }
                }
                check(raster.getRGB(column, row) == colors[nearest], "exact nearest, stable tie");
            }
        }
    }

    /** Requires the supplied invalid operation to throw IllegalArgumentException.
     * @param action operation expected to fail
     */
    private static void expectRejected(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Expected rejection");
    }

    /** Fails the verification immediately when its condition is false.
     * @param condition assertion result
     * @param label diagnostic identifying the case
     */
    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }
}
