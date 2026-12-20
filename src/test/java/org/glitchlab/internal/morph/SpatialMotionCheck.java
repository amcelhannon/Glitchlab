package org.glitchlab.internal.morph;

import java.util.Arrays;
import java.util.SplittableRandom;

/** Direct reference checks for bucket membership and force-free motion. */
public final class SpatialMotionCheck {
    /** Prevents construction of this static verification utility.
     */
    private SpatialMotionCheck() { }
    /** Number of successful assertions recorded during this verification. */
    private static int assertions;

    /** Exercises exact spatial queries and motion behavior across adversarial and degenerate configurations.
     */
    public static void run() {
        assertions = 0;
        var random = new SplittableRandom(7421);
        for (int width : new int[]{1, 2, 5, 9}) {
            for (int height : new int[]{1, 3, 6}) {
                int count = width * height;
                var buckets = new SpatialBucketGrid(width, height, count);
                for (int iteration = 0; iteration < 40; iteration++) {
                    float[] x = new float[count], y = new float[count];
                    for (int i = 0; i < count; i++) {
                        x[i] = iteration % 4 == 0 ? .5f : (float) random.nextDouble(width);
                        y[i] = iteration % 4 == 0 ? .5f : (float) random.nextDouble(height);
                        x[i] = Math.min(x[i], Math.nextDown((float) width));
                        y[i] = Math.min(y[i], Math.nextDown((float) height));
                    }
                    buckets.rebuild(x, y);
                    for (int row = 0; row < height; row++) {
                        for (int column = 0; column < width; column++) {
                            int actual = buckets.firstSiteIndex(column, row);
                            for (int site = 0; site < count; site++) {
                                if (x[site] >= column && x[site] < column + 1
                                        && y[site] >= row && y[site] < row + 1) {
                                    check(actual == site, "membership or ascending order");
                                    actual = buckets.nextSiteIndex(actual);
                                }
                            }
                            check(actual == -1, "unexpected site or stale link");
                        }
                    }
                    for (int i = 0; i < count; i++) {
                        for (int j = i + 1; j < count; j++) {
                            double dx = x[i] - x[j], dy = y[i] - y[j];
                            if (dx * dx + dy * dy < 2.25) {
                                check(Math.abs(buckets.calculateBucketColumn(x[i]) - buckets.calculateBucketColumn(x[j])) <= 2
                                        && Math.abs(buckets.calculateBucketRow(y[i]) - buckets.calculateBucketRow(y[j])) <= 2,
                                        "interaction candidate omitted");
                            }
                        }
                    }
                }
                check(buckets.calculateBucketColumn(-1) == 0 && buckets.calculateBucketColumn(width) == width - 1, "horizontal clamping");
                check(buckets.calculateBucketRow(-1) == 0 && buckets.calculateBucketRow(height) == height - 1, "vertical clamping");
                int[] assignment = new int[count];
                for (int i = 0; i < count; i++) assignment[i] = count - 1 - i;
                for (int steps : new int[]{2, 7, 30, 120}) {
                    var motion = MorphTrajectory.simulateMorphTrajectory(width, height, assignment, steps, new MorphTrajectory.MotionMultipliers(1, 0, 0));
                    for (int step = 0; step <= steps; step++) {
                        double t = (double) step / steps;
                        // Independent cubic polynomial for the force-free path.
                        double progress = 3 * t * t - 2 * t * t * t;
                        float[][] positions = motion.interpolatePositionsAtProgress(t);
                        for (int i = 0; i < count; i++) {
                            int destination = count - 1 - i;
                            double expectedX = (1 - progress) * (i % width + .5) + progress * (destination % width + .5);
                            double expectedY = (1 - progress) * (i / width + .5) + progress * (destination / width + .5);
                            check(Math.abs(positions[0][i] - expectedX) < 2e-6, "force-free x");
                            check(Math.abs(positions[1][i] - expectedY) < 2e-6, "force-free y");
                        }
                    }
                    float[][] a = motion.interpolatePositionsAtProgress(.43);
                    assignment[0] = -1;
                    check(Arrays.equals(a[0], motion.interpolatePositionsAtProgress(.43)[0]), "input not retained");
                    assignment[0] = count - 1;
                    a[0][0] = -100;
                    check(motion.interpolatePositionsAtProgress(.43)[0][0] >= 0, "returned array not retained");
                    rejects(() -> motion.interpolatePositionsAtProgress(Double.NaN));
                    rejects(() -> motion.interpolatePositionsAtProgress(-.01));
                    rejects(() -> motion.interpolatePositionsAtProgress(1.01));
                }
            }
        }
        rejects(() -> new SpatialBucketGrid(0, 1, 1));
        rejects(() -> new SpatialBucketGrid(1, 1, -1));
        rejects(() -> new SpatialBucketGrid(1, 1, 2).rebuild(new float[1], new float[2]));
        rejects(() -> new SpatialBucketGrid(1, 1, 2).rebuild(new float[2], new float[1]));
        System.out.println("SpatialMotionCheck: " + assertions + " assertions passed.");
    }

    /** Requires the supplied invalid operation to throw IllegalArgumentException.
     * @param action operation expected to fail
     */
    private static void rejects(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException expected) { assertions++; return; }
        throw new AssertionError("Invalid input accepted");
    }

    /** Fails the verification immediately when its condition is false.
     * @param condition assertion result
     * @param message diagnostic on failure
     */
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        assertions++;
    }
}
