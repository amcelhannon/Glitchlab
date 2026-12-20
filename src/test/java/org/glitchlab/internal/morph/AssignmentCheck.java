package org.glitchlab.internal.morph;

import org.glitchlab.api.morph.VoronoiMorphParameters;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.SplittableRandom;

/** Independent brute-force tree checks and assignment invariants. */
public final class AssignmentCheck {
    /** Prevents construction of this static verification utility.
     */
    private AssignmentCheck() { }

    /** Compares nearest-neighbor and assignment behavior to independent references and checks preparation.
     */
    public static void run() {
        var random = new SplittableRandom(773);
        verifyTree(random);
        verifyAssignments(random);
        verifyPreparation(random);
        System.out.println("Voronoi assignment: exact tree/deletion, five strategies, permutation, refinement, ARGB and budget passed");
    }

    /** Exercises nearest-neighbor queries on seeded point sets.
     * @param random seeded generator for reproducible fixtures
     */
    private static void verifyTree(SplittableRandom random) {
        for (int dimensions : new int[]{4, 6}) {
            double[][] points = new double[300][dimensions];
            for (double[] point : points) {
                for (int axis = 0; axis < dimensions; axis++) point[axis] = random.nextInt(8);
            }
            compareAndConsume(points, random, false);
            // All points are coincident and the query is outside their bounding box.
            // This is the pathological workload that motivated the subtree-bound optimization.
            compareAndConsume(new double[300][dimensions], random, true);
        }
    }

    /** Compares each nearest live point to a brute-force reference, then consumes it.
     * @param points candidate feature vectors
     * @param random seeded generator for reproducible fixtures
     * @param flat whether all feature coordinates are equal
     */
    private static void compareAndConsume(double[][] points, SplittableRandom random, boolean flat) {
        int dimensions = points[0].length;
        var tree = new ColorAssignment.NearestNeighborTree(points, dimensions);
        boolean[] live = new boolean[points.length];
        Arrays.fill(live, true);
        for (int remaining = points.length; remaining > 0; remaining--) {
            double[] query = new double[dimensions];
            for (int axis = 0; axis < dimensions; axis++) query[axis] = flat ? 1 : random.nextDouble(8);
            int nearest = tree.findNearestIndex(query);
            double minimum = Double.POSITIVE_INFINITY;
            for (int candidate = 0; candidate < points.length; candidate++) {
                if (live[candidate]) minimum = Math.min(minimum, squaredDistance(points[candidate], query));
            }
            check(nearest >= 0 && nearest < points.length && live[nearest], "tree returned unavailable index");
            check(squaredDistance(points[nearest], query) == minimum, "exact live nearest");
            live[nearest] = false;
            tree.deactivatePoint(nearest);
        }
    }

    /** Checks deterministic assignments and validates the output as a permutation.
     * @param random seeded generator for reproducible fixtures
     */
    private static void verifyAssignments(SplittableRandom random) {
        BufferedImage source = sample(21, 13, random);
        BufferedImage target = sample(21, 13, random);
        int[] sourceBefore = pixels(source), targetBefore = pixels(target);
        for (var strategy : VoronoiMorphParameters.Strategy.values()) {
            for (double proximity : new double[]{0, .1}) {
                int[] base = ColorAssignment.assignSourceCellsToTargets(source, target, strategy, 12, proximity, 0);
                int[] refined = ColorAssignment.assignSourceCellsToTargets(source, target, strategy, 12, proximity, 32);
                check(Arrays.equals(refined, ColorAssignment.assignSourceCellsToTargets(source, target, strategy, 12, proximity, 32)),
                        "deterministic replay: " + strategy);
                verifyPermutation(base, sourceBefore.length);
                verifyPermutation(refined, sourceBefore.length);
                // Use the declared feature/contrast implementation, but independently evaluate the swap objective.
                double[][] sourceFeatures = ColorAssignment.calculateCellFeatures(source, proximity);
                double[][] targetFeatures = ColorAssignment.calculateCellFeatures(target, proximity);
                double[] contrast = ColorAssignment.calculateLocalContrast(targetFeatures, 21, 13);
                check(objective(refined, sourceFeatures, targetFeatures, contrast)
                        <= objective(base, sourceFeatures, targetFeatures, contrast) + 1e-10,
                        "refinement objective cannot increase: " + strategy);
            }
        }
        check(VoronoiMorphParameters.defaults().strategy() == VoronoiMorphParameters.Strategy.HYBRID, "approved default strategy");
        check(Arrays.equals(ColorAssignment.assignSourceCellsToTargets(source, target, VoronoiMorphParameters.defaults().strategy(), 12, .1, 32),
                ColorAssignment.assignSourceCellsToTargets(source, target, VoronoiMorphParameters.Strategy.HYBRID, 12, .1, 32)),
                "default matches explicit hybrid");
        check(Arrays.equals(sourceBefore, pixels(source)) && Arrays.equals(targetBefore, pixels(target)),
                "input ownership");
    }

    /** Requires every source index to occur exactly once in the assignment.
     * @param assignment target-to-source assignment indices
     * @param count expected number of entries
     */
    private static void verifyPermutation(int[] assignment, int count) {
        check(assignment.length == count, "assignment length");
        int[] sorted = assignment.clone();
        Arrays.sort(sorted);
        for (int index = 0; index < count; index++) check(sorted[index] == index, "assignment permutation");
    }

    /** Calculates the reference contrast-weighted assignment objective.
     * @param assignment target-to-source assignment indices
     * @param source source feature vectors
     * @param target target feature vectors
     * @param contrast per-target contrast weights
     * @return reference assignment cost
     */
    private static double objective(int[] assignment, double[][] source, double[][] target, double[] contrast) {
        double sum = 0;
        for (int i = 0; i < assignment.length; i++) {
            double[] a = source[assignment[i]], b = target[i];
            double color = 0;
            for (int axis = 0; axis < 4; axis++) {
                double difference = a[axis] - b[axis];
                color += difference * difference;
            }
            double dx = a[4] - b[4], dy = a[5] - b[5];
            sum += (1 + 3 * contrast[i]) * color + dx * dx + dy * dy;
        }
        return sum;
    }

    /** Checks complete morph preparation using seeded image fixtures.
     * @param random seeded generator for reproducible fixtures
     */
    private static void verifyPreparation(SplittableRandom random) {
        BufferedImage source = sample(21, 13, random);
        BufferedImage target = sample(21, 13, random);
        var prepared = PreparedImagesForMorphing.fitImagesToCellGrid(source, target, 100, VoronoiMorphParameters.Fit.CENTER_CROP);
        check(prepared.source().getWidth() * prepared.source().getHeight() <= 100, "cell budget");
        var nativeSource = PreparedImagesForMorphing.fitImagesToCellGrid(source, target, 1000, VoronoiMorphParameters.Fit.PAD).source();
        check(Arrays.equals(pixels(source), pixels(nativeSource)), "native ARGB preservation");
        var invisible = new BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB);
        invisible.setRGB(0, 0, 0x00ff0000);
        invisible.setRGB(1, 0, 0x0000ff00);
        var features = ColorAssignment.calculateCellFeatures(invisible, 0);
        check(squaredDistance(features[0], features[1]) == 0, "hidden RGB ignored");
    }

    /** Creates a seeded random-color image for assignment and preparation verification.
     * @param width width in pixels
     * @param height height in pixels
     * @param random seeded generator for reproducible fixtures
     * @return independent fixture image
     */
    private static BufferedImage sample(int width, int height, SplittableRandom random) {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) image.setRGB(x, y, random.nextInt());
        }
        return image;
    }

    /** Reads an independent row-major copy of all packed ARGB pixels.
     * @param image image under test
     * @return independent packed pixel array
     */
    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    /** Calculates squared Euclidean distance without the production search implementation.
     * @param point candidate point
     * @param query query point
     * @return squared Euclidean distance
     */
    private static double squaredDistance(double[] point, double[] query) {
        double total = 0;
        for (int axis = 0; axis < point.length; axis++) {
            double delta = point[axis] - query[axis];
            total += delta * delta;
        }
        return total;
    }

    /** Fails the verification immediately when its condition is false.
     * @param condition assertion result
     * @param label diagnostic identifying the case
     */
    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }
}
