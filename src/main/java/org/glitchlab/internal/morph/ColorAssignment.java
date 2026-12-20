package org.glitchlab.internal.morph;

import org.glitchlab.api.morph.VoronoiMorphParameters.Strategy;
import org.glitchlab.internal.ARGB;
import org.glitchlab.internal.ParameterValidation;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Objects;
import java.util.SplittableRandom;

/**
 * Assigns each target cell exactly one distinct source cell, using color similarity
 * and optional spatial proximity. Target priority controls the greedy assignment;
 * subsequent pair swaps reduce a contrast-weighted objective. This is a heuristic,
 * not a globally optimal assignment or a Voronoi rasterizer.
 *
 * Pixel-rearrangement inspiration: Spu7Nix, obamify
 * (https://github.com/Spu7Nix/obamify, MIT, copyright 2025 Spu7Nix).
 * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search",
 * for the feature metric, priority distributions, tree traversal and refinement mathematics.
 */
public final class ColorAssignment {
    /** Existing artistic minimum spatial-distance weight. */
    public static final double MIN_PROXIMITY = 0;
    /** Existing artistic preferred spatial-distance weight. */
    public static final double PREFERRED_PROXIMITY = 0.025;
    /** Existing artistic maximum spatial-distance weight; technical maximum is 1. */
    public static final double MAX_PROXIMITY = 0.25;

    // Feature layout: opacity-weighted Oklab, opacity, scaled cell-center coordinates.
    /** Offset of opacity-weighted Oklab lightness in each feature vector. */
    private static final int LIGHTNESS_INDEX = 0;
    /** Offset of opacity-weighted Oklab a chroma. */
    private static final int COLOR_A_INDEX = 1;
    /** Offset of opacity-weighted Oklab b chroma. */
    private static final int COLOR_B_INDEX = 2;
    /** Offset of the independent opacity feature. */
    private static final int ALPHA_INDEX = 3;
    /** Number of color and opacity coordinates before spatial features. */
    private static final int COLOR_FEATURE_COUNT = 4;
    /** Offset of the scaled horizontal cell-center coordinate. */
    private static final int X_INDEX = COLOR_FEATURE_COUNT;
    /** Offset of the scaled vertical cell-center coordinate. */
    private static final int Y_INDEX = X_INDEX + 1;
    /** Total dimensionality of the matching vector. */
    private static final int FEATURE_COUNT = Y_INDEX + 1;
    /** Offset from integer grid corners to cell centers. */
    private static final double CELL_CENTER_OFFSET = 0.5;

    // IEC 61966-2-1 sRGB inverse transfer function, also published in CSS Color 4.
    // https://www.w3.org/TR/css-color-4/#color-conversion-code
    /** IEC sRGB encoded-channel cutoff separating linear and power branches. */
    private static final double SRGB_LINEAR_THRESHOLD = 0.04045;
    /** IEC sRGB low-channel inverse-transfer divisor. */
    private static final double SRGB_LINEAR_DIVISOR = 12.92;
    /** IEC sRGB high-channel inverse-transfer additive offset. */
    private static final double SRGB_OFFSET = 0.055;
    /** IEC sRGB high-channel inverse-transfer divisor. */
    private static final double SRGB_SCALE = 1.055;
    /** IEC sRGB inverse-transfer power exponent. */
    private static final double SRGB_EXPONENT = 2.4;
    /** Lookup of linear-light channel values for all encoded byte values. */
    private static final double[] LINEAR_SRGB_BY_CHANNEL = createLinearSRGBLookupTable();

    // Björn Ottosson's linear sRGB -> Oklab matrices (updated 2021-01-25).
    // https://bottosson.github.io/posts/oklab/ — reference code offered as public domain or MIT.
    // Rows form LMS-like responses, then L/a/b coordinates from their cube roots.
    /** Ottosson Oklab reference matrix converting linear sRGB to LMS-like responses. */
    private static final double[][] LINEAR_RGB_TO_LMS = {
            {0.4122214708, 0.5363325363, 0.0514459929},
            {0.2119034982, 0.6806995451, 0.1073969566},
            {0.0883024619, 0.2817188376, 0.6299787005}
    };
    /** Ottosson reference matrix converting cube-root LMS responses to Oklab. */
    private static final double[][] LMS_ROOTS_TO_OKLAB = {
            {0.2104542553, 0.7936177850, -0.0040720468},
            {1.9779984951, -2.4285922050, 0.4505937099},
            {0.0259040371, 0.7827717662, -0.8086757660}
    };

    // Existing project-specific heuristics, not constants of Oklab or k-d trees.
    // The original rationale for these exact settings is not documented.
    // Chebyshev distances in grid cells for multiscale local contrast sampling.
    /** Chebyshev grid distances for multiscale contrast sampling. */
    private static final int[] CONTRAST_SAMPLING_DISTANCES = {1, 3};
    /** Baseline contribution of matching color error in swap refinement. */
    private static final double REFINEMENT_BASE_COLOR_WEIGHT = 1.0;
    /** Additional contrast-dependent weighting of refinement error. */
    private static final double REFINEMENT_CONTRAST_WEIGHT = 3.0;
    /** Histogram bin count for each Oklab coordinate. */
    private static final int COLOR_BINS_PER_AXIS = 16;
    /** Histogram bin count for opacity. */
    private static final int ALPHA_BINS = 4;
    /** Project-specific shift applied to signed chroma before histogram indexing. */
    private static final double CHROMA_BIN_OFFSET = 0.4;
    /** Project-specific scale of shifted chroma for histogram indexing. */
    private static final double CHROMA_BIN_SCALE = 20.0;
    /** Product of the three Oklab axis counts and opacity bin count. */
    private static final int TOTAL_COLOR_BINS = COLOR_BINS_PER_AXIS * COLOR_BINS_PER_AXIS
            * COLOR_BINS_PER_AXIS * ALPHA_BINS;
    /** Positive supply adjustment preventing division by zero for absent source colors. */
    private static final int SUPPLY_PSEUDOCOUNT = 1;
    /** Relative scarcity contribution to hybrid priority. */
    private static final double SCARCITY_COMPONENT_WEIGHT = 0.5;
    /** Positive baseline rate for randomized priority selection. */
    private static final double PRIORITY_BASE_RATE = 0.25;
    /** Contrast contribution to the weighted priority rate. */
    private static final double WEIGHTED_CONTRAST_RATE = 4.0;
    /** Rate scale applied to components of hybrid priority. */
    private static final double HYBRID_COMPONENT_RATE = 2.0;
    // Refinement seed offset. Its origin and selection rationale are undocumented.
    /** Separates refinement sampling from initial priority sampling; original selection rationale unknown. */
    private static final long REFINEMENT_SEED_OFFSET = 0x5d3d01ab04c73111L;

    /**
     * Prevents instances of this stateless assignment utility.
     * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
     */
    private ColorAssignment() {}

    /**
     * Assigns one source cell to each target cell of equally sized prepared images.
     * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
     * @param source image supplying the cell colors; not modified or retained
     * @param target image supplying the desired arrangement; not modified or retained
     * @param strategy target-cell priority policy
     * @param seed seed controlling randomized priorities, ties and refinement attempts
     * @param proximity spatial-distance weight in [0, 1], zero ignores position
     * @param swapsPerCell nonnegative number of proposed swaps per target cell
     * @return target-index to source-index permutation, in row-major order
     * @throws IllegalArgumentException if dimensions differ or settings are invalid
     */
    public static int[] assignSourceCellsToTargets(BufferedImage source, BufferedImage target, Strategy strategy,
                              long seed, double proximity, int swapsPerCell) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(strategy, "strategy");
        int width = source.getWidth();
        int height = source.getHeight();
        if (width != target.getWidth() || height != target.getHeight()) {
            throw new IllegalArgumentException("Prepared dimensions must match");
        }
        ParameterValidation.validateNormalizedValue(proximity, "proximity");
        if (swapsPerCell < 0) {
            throw new IllegalArgumentException("swapsPerCell must be nonnegative");
        }
        double[][] sourceFeatures = calculateCellFeatures(source, proximity);
        double[][] targetFeatures = calculateCellFeatures(target, proximity);
        double[] contrast = calculateLocalContrast(targetFeatures, width, height);
        double[] scarcity = switch (strategy) {
            case COLOR_SCARCITY, HYBRID -> calculateColorScarcity(sourceFeatures, targetFeatures);
            default -> null;
        };
        int[] targetOrder = calculateTargetOrder(strategy, contrast, scarcity, seed);
        int[] assignment = assignNearestAvailableCells(sourceFeatures, targetFeatures, targetOrder);
        refineByPairSwaps(assignment, sourceFeatures, targetFeatures, contrast, seed, swapsPerCell);
        return assignment;
    }

    /**
     * Greedily matches each target in priority order to the nearest remaining source feature.
     * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
     * @param sourceFeatures source cell feature vectors
     * @param targetFeatures target cell feature vectors
     * @param targetOrder permutation of target indices, highest priority first
     * @return target-index to source-index permutation
     */
    private static int[] assignNearestAvailableCells(double[][] sourceFeatures,
            double[][] targetFeatures, int[] targetOrder) {
        var tree = new NearestNeighborTree(sourceFeatures, FEATURE_COUNT);
        int[] assignment = new int[targetFeatures.length];
        for (int targetIndex : targetOrder) {
            int sourceIndex = tree.findNearestIndex(targetFeatures[targetIndex]);
            assignment[targetIndex] = sourceIndex;
            tree.deactivatePoint(sourceIndex);
        }
        return assignment;
    }

    /**
     * Proposes random pair exchanges, accepting only a strict decrease in the local objective.
     * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
     * @param assignment permutation to modify in place
     * @param sourceFeatures source cell feature vectors
     * @param targetFeatures target cell feature vectors
     * @param contrast normalized contrast per target cell
     * @param seed base assignment seed, combined with the existing refinement offset
     * @param swapsPerCell proposed exchanges per cell, including skipped/rejected proposals
     */
    private static void refineByPairSwaps(int[] assignment, double[][] sourceFeatures,
            double[][] targetFeatures, double[] contrast, long seed, int swapsPerCell) {
        int cellCount = assignment.length;
        long attempts = (long) cellCount * swapsPerCell;
        SplittableRandom random = new SplittableRandom(seed ^ REFINEMENT_SEED_OFFSET);
        for (long attempt = 0; attempt < attempts; attempt++) {
            int firstTarget = random.nextInt(cellCount);
            int secondTarget = random.nextInt(cellCount);
            if (firstTarget == secondTarget) {
                continue;
            }
            int firstSource = assignment[firstTarget];
            int secondSource = assignment[secondTarget];
            double oldCost = calculateAssignmentCost(sourceFeatures[firstSource],
                    targetFeatures[firstTarget], contrast[firstTarget])
                    + calculateAssignmentCost(sourceFeatures[secondSource],
                    targetFeatures[secondTarget], contrast[secondTarget]);
            double swappedCost = calculateAssignmentCost(sourceFeatures[secondSource],
                    targetFeatures[firstTarget], contrast[firstTarget])
                    + calculateAssignmentCost(sourceFeatures[firstSource],
                    targetFeatures[secondTarget], contrast[secondTarget]);
            // Only these two terms of the full objective change. Exchanging indices
            // preserves the one-to-one mapping even if source colors are identical.
            if (swappedCost < oldCost) {
                assignment[firstTarget] = secondSource;
                assignment[secondTarget] = firstSource;
            }
        }
    }

    /**
     * Computes the local refinement cost, not the unweighted greedy-search distance.
     * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
     * @param source source cell feature vector
     * @param target target cell feature vector
     * @param contrast normalized target contrast in [0, 1]
     * @return contrast-weighted squared color/opacity error plus squared spatial error
     */
    private static double calculateAssignmentCost(double[] source, double[] target, double contrast) {
        return (REFINEMENT_BASE_COLOR_WEIGHT + REFINEMENT_CONTRAST_WEIGHT * contrast)
                * calculateSquaredDistance(source, target, COLOR_FEATURE_COUNT)
                + square(source[X_INDEX] - target[X_INDEX])
                + square(source[Y_INDEX] - target[Y_INDEX]);
    }

    /**
     * Builds the six-dimensional matching feature for each cell, in row-major order.
     * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
     * @param image prepared image; getRGB supplies standard eight-bit ARGB values
     * @param proximity normalized spatial-distance weight
     * @return independent feature arrays; hidden RGB of fully transparent cells is ignored
     */
    static double[][] calculateCellFeatures(BufferedImage image, double proximity) {
        int width = image.getWidth();
        int height = image.getHeight();
        int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
        double[][] features = new double[pixels.length][];
        // Squaring these scaled coordinates adds proximity * squared displacement / diagonal².
        double spatialScale = Math.sqrt(proximity) / Math.hypot(width, height);
        for (int index = 0; index < pixels.length; index++) {
            features[index] = calculateCellFeature(pixels[index], index % width,
                    index / width, spatialScale);
        }
        return features;
    }

    /**
     * Represents a cell as a six-dimensional feature vector containing
     * its opacity-weighted Oklab color, opacity and scaled position.
     * The vector is used to compare source and target cells.
     * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
     * @param pixel packed ARGB pixel
     * @param x cell column
     * @param y cell row
     * @param spatialScale square root of proximity divided by grid diagonal
     * @return [alpha*L, alpha*a, alpha*b, alpha, scaled x center, scaled y center]
     */
    private static double[] calculateCellFeature(int pixel, int x, int y, double spatialScale) {
        double alpha = ARGB.getAlpha(pixel) / (double) ARGB.MAX_CHANNEL_VALUE;
        double red = LINEAR_SRGB_BY_CHANNEL[ARGB.getRed(pixel)];
        double green = LINEAR_SRGB_BY_CHANNEL[ARGB.getGreen(pixel)];
        double blue = LINEAR_SRGB_BY_CHANNEL[ARGB.getBlue(pixel)];
        double lRoot = Math.cbrt(calculateDotProduct3D(LINEAR_RGB_TO_LMS[0], red, green, blue));
        double mRoot = Math.cbrt(calculateDotProduct3D(LINEAR_RGB_TO_LMS[1], red, green, blue));
        double sRoot = Math.cbrt(calculateDotProduct3D(LINEAR_RGB_TO_LMS[2], red, green, blue));
        // Multiplying Oklab by opacity is this project's matching heuristic,
        // not part of Ottosson's color conversion or a compositing formula.
        return new double[]{
                alpha * calculateDotProduct3D(LMS_ROOTS_TO_OKLAB[0], lRoot, mRoot, sRoot),
                alpha * calculateDotProduct3D(LMS_ROOTS_TO_OKLAB[1], lRoot, mRoot, sRoot),
                alpha * calculateDotProduct3D(LMS_ROOTS_TO_OKLAB[2], lRoot, mRoot, sRoot),
                alpha,
                (x + CELL_CENTER_OFFSET) * spatialScale,
                (y + CELL_CENTER_OFFSET) * spatialScale
        };
    }

    /**
     * Precomputes the exact existing inverse sRGB transfer function for eight-bit input.
     * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
     * @return linear-light channel values indexed by unsigned ARGB channel value
     */
    private static double[] createLinearSRGBLookupTable() {
        double[] lookup = new double[ARGB.MAX_CHANNEL_VALUE + 1];
        for (int channel = 0; channel < lookup.length; channel++) {
            double encoded = channel / (double) ARGB.MAX_CHANNEL_VALUE;
            if (encoded <= SRGB_LINEAR_THRESHOLD) {
                lookup[channel] = encoded / SRGB_LINEAR_DIVISOR;
            } else {
                lookup[channel] = Math.pow((encoded + SRGB_OFFSET) / SRGB_SCALE, SRGB_EXPONENT);
            }
        }
        return lookup;
    }

    /**
     * Multiplies a three-coefficient matrix row by a three-component vector.
     * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
     * @param row matrix row with exactly three coefficients
     * @param first first vector component
     * @param second second vector component
     * @param third third vector component
     * @return scalar dot product, retaining the existing arithmetic order
     */
    private static double calculateDotProduct3D(double[] row, double first, double second, double third) {
        return row[0] * first + row[1] * second + row[2] * third;
    }

    /**
     * Squares a scalar difference without introducing a square-root operation.
     * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
     * @param difference signed scalar difference
     * @return squared difference
     */
    private static double square(double difference) {
        return difference * difference;
    }

    /**
     * Computes squared Euclidean distance over a prefix of two feature vectors.
     * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
     * @param first first feature vector
     * @param second second feature vector
     * @param dimensions number of leading coordinates to compare
     * @return sum of squared coordinate differences
     */
    private static double calculateSquaredDistance(double[] first, double[] second, int dimensions) {
        double sum = 0;
        for (int dimension = 0; dimension < dimensions; dimension++) {
            sum += square(first[dimension] - second[dimension]);
        }
        return sum;
    }

    /**
     * Averages color/opacity distance to valid neighbors at the configured sampling distances.
     * Samples eight compass directions at each Chebyshev distance (in grid cells).
     * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search",
     * for the sampling geometry and distinction from Euclidean color/opacity distance.
     * @param targetFeatures target cell features, in row-major order
     * @param width grid width in cells
     * @param height grid height in cells
     * @return contrast scores divided by their maximum, or all zero for a flat image
     */
    static double[] calculateLocalContrast(double[][] targetFeatures, int width, int height) {
        double[] contrast = new double[targetFeatures.length];
        for (int index = 0; index < targetFeatures.length; index++) {
            int x = index % width;
            int y = index / width;
            double sum = 0;
            int neighborCount = 0;
            // Sample eight compass directions at each distance, skipping out-of-grid neighbors.
            for (int samplingDistance : CONTRAST_SAMPLING_DISTANCES) {
                for (int dy = -samplingDistance; dy <= samplingDistance; dy += samplingDistance) {
                    for (int dx = -samplingDistance; dx <= samplingDistance; dx += samplingDistance) {
                        if (dx == 0 && dy == 0) {
                            continue;
                        }
                        int neighborX = x + dx;
                        int neighborY = y + dy;
                        if (neighborX < 0 || neighborX >= width || neighborY < 0 || neighborY >= height) {
                            continue;
                        }
                        int neighbor = neighborY * width + neighborX;
                        sum += Math.sqrt(calculateSquaredDistance(targetFeatures[index],
                                targetFeatures[neighbor], COLOR_FEATURE_COUNT));
                        neighborCount++;
                    }
                }
            }
            contrast[index] = neighborCount == 0 ? 0 : sum / neighborCount;
        }
        normalizeByMaximum(contrast);
        return contrast;
    }

    /**
     * Estimates color scarcity once, before any source cells are consumed.
     * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
     * @param sourceFeatures source features supplying the available colors
     * @param targetFeatures target features representing color demand
     * @return average of separately normalized nearest-color error and log demand/supply scores
     */
    private static double[] calculateColorScarcity(double[][] sourceFeatures, double[][] targetFeatures) {
        int[] supply = new int[TOTAL_COLOR_BINS];
        int[] demand = new int[TOTAL_COLOR_BINS];
        for (int index = 0; index < sourceFeatures.length; index++) {
            supply[calculateColorBin(sourceFeatures[index])]++;
            demand[calculateColorBin(targetFeatures[index])]++;
        }
        // The tree searches only the four color/opacity coordinates; no copies of
        // the vectors are needed and spatial proximity cannot influence scarcity.
        var tree = new NearestNeighborTree(sourceFeatures, COLOR_FEATURE_COUNT);
        double[] error = new double[targetFeatures.length];
        double[] ratio = new double[targetFeatures.length];
        for (int index = 0; index < targetFeatures.length; index++) {
            int bin = calculateColorBin(targetFeatures[index]);
            int nearest = tree.findNearestIndex(targetFeatures[index]);
            error[index] = Math.sqrt(calculateSquaredDistance(sourceFeatures[nearest],
                    targetFeatures[index], COLOR_FEATURE_COUNT));
            // A pseudocount avoids division by zero; log1p compresses large ratios.
            ratio[index] = Math.log1p((double) demand[bin] / (SUPPLY_PSEUDOCOUNT + supply[bin]));
        }
        normalizeByMaximum(error);
        normalizeByMaximum(ratio);
        for (int index = 0; index < error.length; index++) {
            error[index] = SCARCITY_COMPONENT_WEIGHT * error[index]
                    + SCARCITY_COMPONENT_WEIGHT * ratio[index];
        }
        return error;
    }

    /**
     * Maps opacity-weighted Oklab and opacity into the existing coarse histogram.
     * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
     * @param feature cell feature vector
     * @return flattened bin index; out-of-range chroma coordinates are clamped
     */
    private static int calculateColorBin(double[] feature) {
        int lightness = Math.clamp((int) (feature[LIGHTNESS_INDEX] * COLOR_BINS_PER_AXIS),
                0, COLOR_BINS_PER_AXIS - 1);
        int colorA = Math.clamp((int) ((feature[COLOR_A_INDEX] + CHROMA_BIN_OFFSET) * CHROMA_BIN_SCALE),
                0, COLOR_BINS_PER_AXIS - 1);
        int colorB = Math.clamp((int) ((feature[COLOR_B_INDEX] + CHROMA_BIN_OFFSET) * CHROMA_BIN_SCALE),
                0, COLOR_BINS_PER_AXIS - 1);
        int alpha = Math.clamp((int) (feature[ALPHA_INDEX] * ALPHA_BINS), 0, ALPHA_BINS - 1);
        return ((lightness * COLOR_BINS_PER_AXIS + colorA) * COLOR_BINS_PER_AXIS + colorB)
                * ALPHA_BINS + alpha;
    }

    /**
     * Scales nonnegative finite scores relative to their maximum, preserving all-zero arrays.
     * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
     * @param scores array modified in place
     */
    private static void normalizeByMaximum(double[] scores) {
        double maximum = 0;
        for (double score : scores) {
            maximum = Math.max(maximum, score);
        }
        if (maximum > 0) {
            for (int index = 0; index < scores.length; index++) {
                scores[index] /= maximum;
            }
        }
    }

    /**
     * Determines the target assignment order using the requested priority strategy.
     * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
     * @param strategy priority policy
     * @param contrast normalized contrast per target cell
     * @param scarcity normalized scarcity per target cell, null if unused by the strategy
     * @param seed deterministic priority and tie-shuffle seed
     * @return permutation of target indices in ascending priority-key order
     */
    private static int[] calculateTargetOrder(Strategy strategy, double[] contrast,
            double[] scarcity, long seed) {
        SplittableRandom random = new SplittableRandom(seed);
        Integer[] indices = new Integer[contrast.length];
        double[] keys = new double[indices.length];
        for (int index = 0; index < indices.length; index++) {
            indices[index] = index;
            // Preserve one draw per cell, including strategies that use deterministic keys.
            double uniform = random.nextDouble();
            keys[index] = switch (strategy) {
                case RANDOM -> uniform;
                case CONTRAST -> -contrast[index];
                case WEIGHTED_RANDOM -> calculateExponentialPriority(uniform,
                        PRIORITY_BASE_RATE + WEIGHTED_CONTRAST_RATE * contrast[index]);
                case COLOR_SCARCITY -> -scarcity[index];
                case HYBRID -> calculateExponentialPriority(uniform, PRIORITY_BASE_RATE
                        + HYBRID_COMPONENT_RATE * contrast[index] + HYBRID_COMPONENT_RATE * scarcity[index]);
            };
        }
        // Fisher–Yates shuffle before stable sorting makes equal-priority cells
        // follow seeded random order rather than row-major order.
        for (int index = indices.length - 1; index > 0; index--) {
            int other = random.nextInt(index + 1);
            Integer temporary = indices[index];
            indices[index] = indices[other];
            indices[other] = temporary;
        }
        Arrays.sort(indices, (first, second) -> Double.compare(keys[first], keys[second]));
        int[] order = new int[indices.length];
        for (int index = 0; index < indices.length; index++) {
            order[index] = indices[index];
        }
        return order;
    }

    /**
     * Transforms a uniform sample into an exponential waiting time for weighted ordering.
     * Smaller keys are assigned first; larger rates tend to produce smaller keys.
     * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
     * @param uniform random sample in [0, 1)
     * @param rate positive priority weight
     * @return exponential priority key, using log1p for accuracy near zero
     */
    private static double calculateExponentialPriority(double uniform, double rate) {
        return -Math.log1p(-uniform) / rate;
    }

    /**
     * Balanced static k-d tree with logical deletion and live-subtree counts.
     * See Jon Louis Bentley, "Multidimensional binary search trees used for associative
     * searching" (1975), https://doi.org/10.1145/361002.361007, for the data structure.
     * Static bounding boxes support exact nearest-neighbor queries over active points;
     * worst-case search is linear. Instances are mutable and used sequentially, not shared.
     */
    static final class NearestNeighborTree {
        /** Sentinel for an absent k-d tree node. */
        private static final int NO_NODE = -1;
        /** Feature vectors indexed by original source site. */
        private final double[][] points;
        /** Number of coordinates in each matching vector. */
        private final int dimensions;
        /** Left child index for each tree node, or the absent-node sentinel. */
        private final int[] leftChild;
        /** Right child index for each tree node, or the absent-node sentinel. */
        private final int[] rightChild;
        /** Parent index used to update ancestor availability after consuming a site. */
        private final int[] parent;
        /** Feature coordinate used to partition each subtree. */
        private final int[] splitAxis;
        /** Remaining available sites in each subtree; zero permits pruning. */
        private final int[] activeSubtreeCount;
        /** Whether each source site is still available for assignment. */
        private final boolean[] active;
        /** Flattened lower feature bounds of each subtree. */
        private final double[] lowerBounds;
        /** Flattened upper feature bounds of each subtree. */
        private final double[] upperBounds;
        /** Root node index of the constructed tree. */
        private final int root;
        /** Best available site found during the current search. */
        private int nearestIndex;
        /** Squared feature distance of the current nearest candidate. */
        private double nearestSquaredDistance;

        /**
         * Builds a tree over a fixed prefix of the provided feature coordinates.
         * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
         * @param points finite feature vectors; caller must not modify them while the tree is used
         * @param dimensions positive number of leading coordinates to index and compare
         */
        NearestNeighborTree(double[][] points, int dimensions) {
            this.points = points;
            this.dimensions = dimensions;
            int pointCount = points.length;
            lowerBounds = new double[Math.multiplyExact(pointCount, dimensions)];
            upperBounds = new double[lowerBounds.length];
            leftChild = new int[pointCount];
            rightChild = new int[pointCount];
            parent = new int[pointCount];
            splitAxis = new int[pointCount];
            activeSubtreeCount = new int[pointCount];
            active = new boolean[pointCount];
            Arrays.fill(leftChild, NO_NODE);
            Arrays.fill(rightChild, NO_NODE);
            Arrays.fill(parent, NO_NODE);
            Arrays.fill(active, true);
            Integer[] indices = new Integer[pointCount];
            for (int index = 0; index < pointCount; index++) {
                indices[index] = index;
            }
            root = buildSubtree(indices, 0, pointCount, NO_NODE);
        }

        /**
         * Sorts a subrange by its widest coordinate, then recursively splits at the median.
         * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
         * @param indices shared array of point indices, sorted within this subrange
         * @param from inclusive start of subrange
         * @param to exclusive end of subrange
         * @param parentIndex parent node or NO_NODE for the root
         * @return node index or NO_NODE for an empty subrange
         */
        private int buildSubtree(Integer[] indices, int from, int to, int parentIndex) {
            if (from == to) {
                return NO_NODE;
            }
            int axis = selectWidestAxis(indices, from, to);
            Arrays.sort(indices, from, to,
                    (first, second) -> Double.compare(points[first][axis], points[second][axis]));
            int midpoint = from + (to - from) / 2;
            int node = indices[midpoint];
            splitAxis[node] = axis;
            parent[node] = parentIndex;
            activeSubtreeCount[node] = to - from;
            leftChild[node] = buildSubtree(indices, from, midpoint, node);
            rightChild[node] = buildSubtree(indices, midpoint + 1, to, node);
            calculateSubtreeBounds(node);
            return node;
        }

        /**
         * Selects the coordinate with greatest spread; first coordinate wins ties.
         * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
         * @param indices point indices in the current nonempty subrange
         * @param from inclusive start
         * @param to exclusive end
         * @return split coordinate index
         */
        private int selectWidestAxis(Integer[] indices, int from, int to) {
            int widestAxis = 0;
            double widestSpread = -1;
            for (int dimension = 0; dimension < dimensions; dimension++) {
                double minimum = Double.POSITIVE_INFINITY;
                double maximum = Double.NEGATIVE_INFINITY;
                for (int index = from; index < to; index++) {
                    double value = points[indices[index]][dimension];
                    minimum = Math.min(minimum, value);
                    maximum = Math.max(maximum, value);
                }
                if (maximum - minimum > widestSpread) {
                    widestSpread = maximum - minimum;
                    widestAxis = dimension;
                }
            }
            return widestAxis;
        }

        /**
         * Encloses this point and both child subtrees in an axis-aligned box.
         * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
         * @param node node index whose bounds are initialized in place after its children
         */
        private void calculateSubtreeBounds(int node) {
            // Deletion leaves these original bounds conservative, though less tight.
            for (int dimension = 0; dimension < dimensions; dimension++) {
                int offset = node * dimensions + dimension;
                lowerBounds[offset] = upperBounds[offset] = points[node][dimension];
                if (leftChild[node] != NO_NODE) {
                    includeChildBounds(offset, leftChild[node], dimension);
                }
                if (rightChild[node] != NO_NODE) {
                    includeChildBounds(offset, rightChild[node], dimension);
                }
            }
        }

        /**
         * Extends one coordinate of a node's bounds to include the child's bounds.
         * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
         * @param offset flattened coordinate offset for the parent node
         * @param child child node index
         * @param dimension coordinate index
         */
        private void includeChildBounds(int offset, int child, int dimension) {
            int childOffset = child * dimensions + dimension;
            lowerBounds[offset] = Math.min(lowerBounds[offset], lowerBounds[childOffset]);
            upperBounds[offset] = Math.max(upperBounds[offset], upperBounds[childOffset]);
        }

        /**
         * Calculates a lower bound on the squared distance to any point in a subtree.
         * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
         * @param node subtree root index
         * @param query finite query vector with at least the indexed number of coordinates
         * @return squared distance to the nearest location in the enclosing box
         */
        private double calculateSquaredDistanceToBounds(int node, double[] query) {
            double distance = 0;
            int offset = node * dimensions;
            for (int dimension = 0; dimension < dimensions; dimension++) {
                double value = query[dimension];
                double delta = 0;
                if (value < lowerBounds[offset + dimension]) {
                    delta = lowerBounds[offset + dimension] - value;
                } else if (value > upperBounds[offset + dimension]) {
                    delta = value - upperBounds[offset + dimension];
                }
                distance += delta * delta;
            }
            return distance;
        }

        /**
         * Finds an active point minimizing squared Euclidean distance.
         * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
         * @param query finite query vector with at least the indexed number of coordinates
         * @return index of a nearest active point; first visited point wins exact ties
         * @throws IllegalStateException if all points have been consumed
         */
        int findNearestIndex(double[] query) {
            nearestIndex = NO_NODE;
            nearestSquaredDistance = Double.POSITIVE_INFINITY;
            searchSubtree(root, query);
            if (nearestIndex == NO_NODE) {
                throw new IllegalStateException("No active points");
            }
            return nearestIndex;
        }

        /**
         * Searches a subtree, pruning empty branches and branches unable to improve the best match.
         * Traverses the near side before the far side and updates the current best only
         * when strictly closer; this preserves the existing deterministic tie policy.
         * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
         * @param node subtree root index or NO_NODE
         * @param query finite query vector

         */
        private void searchSubtree(int node, double[] query) {
            if (node == NO_NODE || activeSubtreeCount[node] == 0 || nearestSquaredDistance == 0
                    || calculateSquaredDistanceToBounds(node, query) >= nearestSquaredDistance) {
                return;
            }
            if (active[node]) {
                double distance = calculateSquaredDistance(points[node], query, dimensions);
                if (distance < nearestSquaredDistance) {
                    nearestSquaredDistance = distance;
                    nearestIndex = node;
                }
            }
            int axis = splitAxis[node];
            double delta = query[axis] - points[node][axis];
            int near = delta < 0 ? leftChild[node] : rightChild[node];
            int far = delta < 0 ? rightChild[node] : leftChild[node];
            searchSubtree(near, query);
            // The splitting plane supplies another conservative lower distance bound.
            if (delta * delta < nearestSquaredDistance) {
                searchSubtree(far, query);
            }
        }

        /**
         * Logically deletes a point and decrements every ancestor's active count.
         * See the developer guide, "Voronoi morph — color assignment and nearest-neighbor search".
         * @param index point index previously returned by findNearestIndex
         * @throws IllegalStateException if the point has already been consumed
         */
        void deactivatePoint(int index) {
            if (!active[index]) {
                throw new IllegalStateException("Point already consumed");
            }
            active[index] = false;
            for (int node = index; node != NO_NODE; node = parent[node]) {
                activeSubtreeCount[node]--;
            }
        }
    }
}
