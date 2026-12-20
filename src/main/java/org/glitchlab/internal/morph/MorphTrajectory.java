package org.glitchlab.internal.morph;

import java.util.Objects;

import org.glitchlab.internal.InterpolationMath;
import org.glitchlab.internal.ParameterValidation;

/**
 * Precomputes deterministic cell motion between two arrangements of the same
 * sites. Each site follows a smooth reference path with a damped displacement
 * influenced by nearby sites. The displacement fades out before exact arrival.
 * Prepared samples are private and can be queried in any order.
 * Inspired by Spu7Nix's obamify (https://github.com/Spu7Nix/obamify,
 * MIT, copyright 2025 Spu7Nix). See the developer guide, "Voronoi morph —
 * spatial buckets and motion", for the equations and their limitations.
 */
public final class MorphTrajectory {
    /**
     * Dimensionless multipliers for the reference spring and local interactions.
     * @param attraction reference spring multiplier in (0, 2]
     * @param repulsion separation multiplier in [0, 2], zero disables separation
     * @param alignment velocity alignment multiplier in [0, 2], zero disables alignment
     */
    public record MotionMultipliers(double attraction, double repulsion, double alignment) {
        /** Inclusive upper technical limit of the dimensionless force multipliers. */
        private static final double MAX_MOTION_MULTIPLIER = 2;

        /**
         * Checks the existing technical limits on all three multipliers.
         * See the developer guide, "Voronoi morph — spatial buckets and motion".
         * @throws IllegalArgumentException if a multiplier is invalid
         */
        public MotionMultipliers {
            if (!isValidMotionMultiplier(attraction) || attraction == 0
                    || !isValidMotionMultiplier(repulsion) || !isValidMotionMultiplier(alignment)) {
                throw new IllegalArgumentException("Attraction must be in (0,2]; repulsion and alignment in [0,2]");
            }
        }

        /**
         * Checks a finite multiplier that may be zero to disable an interaction.
         * See the developer guide, "Voronoi morph — spatial buckets and motion".
         * @param multiplier dimensionless motion control
         * @return whether the multiplier lies in [0, 2]
         */
        private static boolean isValidMotionMultiplier(double multiplier) {
            return Double.isFinite(multiplier) && multiplier >= 0 && multiplier <= MAX_MOTION_MULTIPLIER;
        }
    }

    // Existing numerical simulation settings, independent of playback time.
    /** Fixed numerical integration rate independent of playback FPS. */
    private static final int SIMULATION_STEPS_PER_SECOND = 30;
    /** Numerical integration interval in simulation seconds. */
    private static final double SIMULATION_TIME_STEP = 1.0 / SIMULATION_STEPS_PER_SECOND;
    /** Minimum number of integration intervals in a prepared trajectory. */
    private static final int MIN_SIMULATION_STEPS = 2;
    /** Maximum accepted interval count before coordinate allocation. */
    private static final int MAX_SIMULATION_STEPS = 1200;
    /** Offset from a grid corner to the center of a unit cell. */
    private static final double CELL_CENTER = 0.5;

    // Existing local force model; distances use Euclidean grid-cell units.
    // Separation and alignment resemble Craig Reynolds' flocking behaviors
    // (https://www.red3d.com/cwr/boids/), not a claimed implementation of Boids.
    // The original numerical settings are project heuristics, not physical constants.
    /** Maximum separation-force distance in grid-cell units. The same 0.95 cutoff appears in
     * obamify's upstream morph_sim.rs; the source revision for this parameter is unknown. */
    private static final double REPULSION_DISTANCE = 0.95;
    /** Maximum velocity-alignment distance in grid-cell units. */
    private static final double ALIGNMENT_DISTANCE = 1.5;
    /** Bucket radius sufficient to cover the alignment neighborhood. */
    private static final int NEIGHBOR_BUCKET_REACH = (int) Math.ceil(ALIGNMENT_DISTANCE);
    /** Project-specific reference spring coefficient before the attraction multiplier. */
    private static final double REFERENCE_SPRING_STIFFNESS = 36;
    /** Project-specific separation-force scale before the repulsion multiplier. */
    private static final double REPULSION_FORCE_SCALE = 90;
    /** Project-specific velocity alignment scale before the alignment multiplier. */
    private static final double ALIGNMENT_FORCE_SCALE = 2;
    /** Per-axis cap on displacement velocity in grid-cell units per simulation second. */
    private static final double MAX_AXIS_DISPLACEMENT_SPEED = 16;
    /** Per-axis cap on departure from the reference path in grid-cell units. */
    private static final double MAX_AXIS_DISPLACEMENT = 3;
    // Fade displacement during the final quarter of normalized progress.
    /** Inverse of the final-quarter progress interval used to fade displacement. */
    private static final double DISPLACEMENT_FADE_SCALE = 4;
    /** Small inset keeping simulated site coordinates inside the grid. */
    private static final double GRID_EDGE_MARGIN = 0.0001;
    /** Distance below which separation uses a deterministic fallback direction. */
    private static final double COINCIDENT_SITE_DISTANCE = 1e-7;

    // The first multiplier is the 32-bit golden-ratio constant. The second
    // occurs in Austin Appleby's MurmurHash3 fmix32 (public-domain reference):
    // https://github.com/aappleby/smhasher/blob/master/src/MurmurHash3.cpp
    // This local combination is not MurmurHash3; its original selection is unknown.
    /** 32-bit golden-ratio multiplier in the coincident-site direction calculation. */
    private static final long FIRST_SITE_ANGLE_MULTIPLIER = 0x9e3779b9L;
    /** MurmurHash3 fmix32 multiplier used in the local pair-direction calculation. */
    private static final long SECOND_SITE_ANGLE_MULTIPLIER = 0x85ebca6bL;
    /** Low 16-bit mask selecting a discrete fallback angle. */
    private static final long ANGLE_INDEX_MASK = 0xffffL;
    /** Number of discrete fallback separation directions per turn. */
    private static final int ANGLE_INDEX_COUNT = 65536;
    /** Angular spacing of fallback directions in radians. */
    private static final double RADIANS_PER_ANGLE_INDEX = 2 * Math.PI / ANGLE_INDEX_COUNT;

    /** Prepared grid width in cells. */
    private final int width;
    /** Prepared grid height in cells. */
    private final int height;
    /** Number of simulated intervals, excluding the extra initial sample. */
    private final int steps;
    /** Private horizontal coordinates indexed by sample then source site. */
    private final float[][] sampleXCoordinates;
    /** Private vertical coordinates indexed by sample then source site. */
    private final float[][] sampleYCoordinates;

    /**
     * Allocates the private coordinate samples after the caller checks the budget.
     * See the developer guide, "Voronoi morph — spatial buckets and motion".
     * @param width grid width in cells
     * @param height grid height in cells
     * @param steps number of simulation intervals (one extra sample for the start)
     */
    private MorphTrajectory(int width, int height, int steps) {
        this.width = width;
        this.height = height;
        this.steps = steps;
        int siteCount = Math.multiplyExact(width, height);
        sampleXCoordinates = new float[steps + 1][siteCount];
        sampleYCoordinates = new float[steps + 1][siteCount];
    }

    /** Exposes the prepared horizontal grid extent.
     * @return prepared grid width in cells
     */
    public int width() { return width; }

    /** Exposes the prepared vertical grid extent.
     * @return prepared grid height in cells
     */
    public int height() { return height; }

    /**
     * Validates the assignment and simulates every coordinate sample at a fixed
     * 30 Hz numerical clock, independently of the eventual playback duration.
     * See the developer guide, "Voronoi morph — spatial buckets and motion".
     * @param width grid width in cells
     * @param height grid height in cells
     * @param assignment target index to source site index, a permutation of all sites
     * @param steps number of simulation intervals, in [2, 1200]
     * @param controls dimensionless motion multipliers
     * @return independently queryable prepared trajectory; does not retain the assignment
     * @throws IllegalArgumentException if dimensions, assignment or sample budget are invalid
     * @throws ArithmeticException if the grid area exceeds the int range
     * @throws NullPointerException if assignment or controls are null
     */
    public static MorphTrajectory simulateMorphTrajectory(int width, int height, int[] assignment, int steps, MotionMultipliers controls) {
        Objects.requireNonNull(assignment, "assignment");
        Objects.requireNonNull(controls, "controls");
        if (width < 1 || height < 1 || steps < MIN_SIMULATION_STEPS || steps > MAX_SIMULATION_STEPS) {
            throw new IllegalArgumentException("Invalid trajectory dimensions or step count");
        }
        int siteCount = Math.multiplyExact(width, height);
        if (assignment.length != siteCount || 2L * siteCount * (steps + 1) > MorphLimits.trajectoryCoordinateLimit()) {
            throw new IllegalArgumentException("Invalid assignment length or trajectory sample budget exceeded");
        }
        int[] destinationBySite = invertAssignment(assignment);
        MorphTrajectory trajectory = new MorphTrajectory(width, height, steps);
        trajectory.simulateSiteMotion(destinationBySite, controls);
        return trajectory;
    }

    /**
     * Inverts the target-to-source mapping so each moving site knows its destination.
     * See the developer guide, "Voronoi morph — spatial buckets and motion".
     * @param assignment target-indexed source indices
     * @return source-indexed destination indices
     * @throws IllegalArgumentException if the assignment is not a permutation
     */
    private static int[] invertAssignment(int[] assignment) {
        int[] destinationBySite = new int[assignment.length];
        boolean[] seen = new boolean[assignment.length];
        for (int targetIndex = 0; targetIndex < assignment.length; targetIndex++) {
            int siteIndex = assignment[targetIndex];
            if (siteIndex < 0 || siteIndex >= assignment.length || seen[siteIndex]) {
                throw new IllegalArgumentException("Assignment must be a permutation");
            }
            seen[siteIndex] = true;
            destinationBySite[siteIndex] = targetIndex;
        }
        return destinationBySite;
    }

    /**
     * Fills the private samples with smooth reference paths plus bounded force
     * displacements. All sites in an interval use the same previous sample.
     * See the developer guide, "Voronoi morph — spatial buckets and motion".
     * @param destinationBySite validated source-to-target permutation
     * @param controls motion multipliers for the entire simulation
     */
    private void simulateSiteMotion(int[] destinationBySite, MotionMultipliers controls) {
        int siteCount = destinationBySite.length;
        float[] travelX = new float[siteCount];
        float[] travelY = new float[siteCount];
        double[] displacementX = new double[siteCount];
        double[] displacementY = new double[siteCount];
        double[] displacementVelocityX = new double[siteCount];
        double[] displacementVelocityY = new double[siteCount];
        double[] forceX = new double[siteCount];
        double[] forceY = new double[siteCount];
        double[] actualVelocityX = new double[siteCount];
        double[] actualVelocityY = new double[siteCount];
        boolean useNeighborForces = controls.repulsion() > 0 || controls.alignment() > 0;
        SpatialBucketGrid buckets = useNeighborForces ? new SpatialBucketGrid(width, height, siteCount) : null;
        for (int site = 0; site < siteCount; site++) {
            sampleXCoordinates[0][site] = site % width + (float) CELL_CENTER;
            sampleYCoordinates[0][site] = site / width + (float) CELL_CENTER;
            travelX[site] = destinationBySite[site] % width - site % width;
            travelY[site] = destinationBySite[site] / width - site / width;
        }
        // Keep the upper bound strictly inside the grid even after casting to float.
        double maxX = Math.min(width - GRID_EDGE_MARGIN, Math.nextDown((float) width));
        double maxY = Math.min(height - GRID_EDGE_MARGIN, Math.nextDown((float) height));
        double spring = REFERENCE_SPRING_STIFFNESS * controls.attraction();
        // Critical damping for the continuous unit-mass reference spring alone.
        // Neighbor forces and discrete clamping do not share that guarantee.
        double damping = 2 * Math.sqrt(spring);
        for (int step = 1; step <= steps; step++) {
            float[] previousX = sampleXCoordinates[step - 1];
            float[] previousY = sampleYCoordinates[step - 1];
            float[] currentX = sampleXCoordinates[step];
            float[] currentY = sampleYCoordinates[step];
            double progress = (double) step / steps;
            double travelProgress = InterpolationMath.calculateSmoothstepProgress(progress);
            double displacementEnvelope = InterpolationMath.calculateSmoothstepProgress(Math.min(1, (1 - progress) * DISPLACEMENT_FADE_SCALE));
            for (int site = 0; site < siteCount; site++) {
                forceX[site] = -spring * displacementX[site] - damping * displacementVelocityX[site];
                forceY[site] = -spring * displacementY[site] - damping * displacementVelocityY[site];
            }
            if (useNeighborForces) {
                addNeighborForces(buckets, controls, previousX, previousY,
                        actualVelocityX, actualVelocityY, forceX, forceY);
            }
            for (int site = 0; site < siteCount; site++) {
                // Semi-implicit Euler: update velocity first, then use it for displacement.
                // See MuJoCo 2.2.1, Computation, Numerical integration for the general method.
                displacementVelocityX[site] = Math.clamp(displacementVelocityX[site] + SIMULATION_TIME_STEP * forceX[site],
                        -MAX_AXIS_DISPLACEMENT_SPEED, MAX_AXIS_DISPLACEMENT_SPEED);
                displacementVelocityY[site] = Math.clamp(displacementVelocityY[site] + SIMULATION_TIME_STEP * forceY[site],
                        -MAX_AXIS_DISPLACEMENT_SPEED, MAX_AXIS_DISPLACEMENT_SPEED);
                displacementX[site] = Math.clamp(displacementX[site] + SIMULATION_TIME_STEP * displacementVelocityX[site],
                        -MAX_AXIS_DISPLACEMENT, MAX_AXIS_DISPLACEMENT);
                displacementY[site] = Math.clamp(displacementY[site] + SIMULATION_TIME_STEP * displacementVelocityY[site],
                        -MAX_AXIS_DISPLACEMENT, MAX_AXIS_DISPLACEMENT);
                double referenceX = site % width + CELL_CENTER + travelProgress * travelX[site];
                double referenceY = site / width + CELL_CENTER + travelProgress * travelY[site];
                currentX[site] = (float) Math.clamp(referenceX + displacementEnvelope * displacementX[site], GRID_EDGE_MARGIN, maxX);
                currentY[site] = (float) Math.clamp(referenceY + displacementEnvelope * displacementY[site], GRID_EDGE_MARGIN, maxY);
                // Measure actual motion, including reference movement and boundary clamping.
                actualVelocityX[site] = (currentX[site] - previousX[site]) / SIMULATION_TIME_STEP;
                actualVelocityY[site] = (currentY[site] - previousY[site]) / SIMULATION_TIME_STEP;
                if (step == steps) {
                    currentX[site] = destinationBySite[site] % width + (float) CELL_CENTER;
                    currentY[site] = destinationBySite[site] / width + (float) CELL_CENTER;
                }
            }
        }
    }

    /**
     * Adds the repulsion and velocity-alignment contributions to the existing
     * spring and damping forces for every site. Visits nearby buckets in
     * row-major order and processes each unordered site pair once. Two grid
     * squares of reach cover the largest interaction distance.
     * See the developer guide, "Voronoi morph — spatial buckets and motion".
     * @param buckets reusable spatial index, rebuilt for these coordinates
     * @param controls dimensionless force multipliers
     * @param xCoordinates previous horizontal site positions in cells
     * @param yCoordinates previous vertical site positions in cells
     * @param actualVelocityX measured horizontal site velocities in cells/second
     * @param actualVelocityY measured vertical site velocities in cells/second
     * @param forceX existing horizontal force for each site; adds neighbor contributions in place
     * @param forceY existing vertical force for each site; adds neighbor contributions in place
     */
    private static void addNeighborForces(SpatialBucketGrid buckets, MotionMultipliers controls,
            float[] xCoordinates, float[] yCoordinates, double[] actualVelocityX, double[] actualVelocityY,
            double[] forceX, double[] forceY) {
        buckets.rebuild(xCoordinates, yCoordinates);
        for (int site = 0; site < xCoordinates.length; site++) {
            int column = buckets.calculateBucketColumn(xCoordinates[site]);
            int row = buckets.calculateBucketRow(yCoordinates[site]);
            int firstRow = Math.max(0, row - NEIGHBOR_BUCKET_REACH);
            int lastRow = Math.min(buckets.height - 1, row + NEIGHBOR_BUCKET_REACH);
            int firstColumn = Math.max(0, column - NEIGHBOR_BUCKET_REACH);
            int lastColumn = Math.min(buckets.width - 1, column + NEIGHBOR_BUCKET_REACH);
            for (int neighborRow = firstRow; neighborRow <= lastRow; neighborRow++) {
                for (int neighborColumn = firstColumn; neighborColumn <= lastColumn; neighborColumn++) {
                    for (int neighbor = buckets.firstSiteIndex(neighborColumn, neighborRow);
                            neighbor >= 0; neighbor = buckets.nextSiteIndex(neighbor)) {
                        if (neighbor <= site) continue;
                        addPairInteractionForces(site, neighbor, controls, xCoordinates, yCoordinates,
                                actualVelocityX, actualVelocityY, forceX, forceY);
                    }
                }
            }
        }
    }

    /**
     * Adds equal and opposite separation and velocity-alignment forces for one
     * pair within the Euclidean interaction distance. No force is applied outside it.
     * See the developer guide, "Voronoi morph — spatial buckets and motion".
     * @param site lower site index
     * @param neighbor higher site index
     * @param controls dimensionless motion multipliers
     * @param xCoordinates horizontal positions in cells
     * @param yCoordinates vertical positions in cells
     * @param actualVelocityX horizontal velocities in cells/second
     * @param actualVelocityY vertical velocities in cells/second
     * @param forceX existing horizontal force for each site; adds neighbor contributions in place
     * @param forceY existing vertical force for each site; adds neighbor contributions in place
     */
    private static void addPairInteractionForces(int site, int neighbor, MotionMultipliers controls,
            float[] xCoordinates, float[] yCoordinates, double[] actualVelocityX, double[] actualVelocityY,
            double[] forceX, double[] forceY) {
        double differenceX = xCoordinates[site] - xCoordinates[neighbor];
        double differenceY = yCoordinates[site] - yCoordinates[neighbor];
        double squaredDistance = differenceX * differenceX + differenceY * differenceY;
        if (squaredDistance >= ALIGNMENT_DISTANCE * ALIGNMENT_DISTANCE) return;
        double distance = Math.sqrt(squaredDistance);
        double pairForceX = 0;
        double pairForceY = 0;
        if (distance < REPULSION_DISTANCE && controls.repulsion() > 0) {
            if (distance < COINCIDENT_SITE_DISTANCE) {
                // A deterministic direction avoids division by zero or unstable normalization.
                double angle = calculateCoincidentSiteAngle(site, neighbor);
                differenceX = Math.cos(angle);
                differenceY = Math.sin(angle);
            } else {
                differenceX /= distance;
                differenceY /= distance;
            }
            double repulsion = REPULSION_FORCE_SCALE * controls.repulsion() * (1 - distance / REPULSION_DISTANCE);
            pairForceX += repulsion * differenceX;
            pairForceY += repulsion * differenceY;
        }
        double alignment = ALIGNMENT_FORCE_SCALE * controls.alignment() * (1 - distance / ALIGNMENT_DISTANCE);
        pairForceX += alignment * (actualVelocityX[neighbor] - actualVelocityX[site]);
        pairForceY += alignment * (actualVelocityY[neighbor] - actualVelocityY[site]);
        // Add this pair’s contribution to both sites without replacing earlier forces.
        forceX[site] += pairForceX;
        forceY[site] += pairForceY;
        forceX[neighbor] -= pairForceX;
        forceY[neighbor] -= pairForceY;
    }

    /**
     * Maps a stable ordered pair of site indices to one of 65,536 angle steps.
     * This is a deterministic tie direction, not a random-number generator.
     * See the developer guide, "Voronoi morph — spatial buckets and motion".
     * @param site lower site index
     * @param neighbor higher site index
     * @return angle in radians in [0, 2π)
     */
    private static double calculateCoincidentSiteAngle(int site, int neighbor) {
        long angleIndex = (site * FIRST_SITE_ANGLE_MULTIPLIER + neighbor * SECOND_SITE_ANGLE_MULTIPLIER) & ANGLE_INDEX_MASK;
        return angleIndex * RADIANS_PER_ANGLE_INDEX;
    }

    /**
     * Linearly interpolates between the adjacent stored simulation samples.
     * See the developer guide, "Voronoi morph — spatial buckets and motion".
     * @param progress normalized morph progress in [0, 1], not playback seconds
     * @return independent arrays {horizontal coordinates, vertical coordinates}, in site-index order
     * @throws IllegalArgumentException if progress is outside [0, 1] or nonfinite
     */
    public float[][] interpolatePositionsAtProgress(double progress) {
        if (!ParameterValidation.isNormalizedValue(progress)) {
            throw new IllegalArgumentException("Progress must be in [0,1]");
        }
        double sampleIndex = progress * steps;
        int lowerSample = (int) sampleIndex;
        int upperSample = Math.min(steps, lowerSample + 1);
        float fraction = (float) (sampleIndex - lowerSample);
        float[] xCoordinates = sampleXCoordinates[lowerSample].clone();
        float[] yCoordinates = sampleYCoordinates[lowerSample].clone();
        if (fraction != 0) {
            for (int site = 0; site < xCoordinates.length; site++) {
                xCoordinates[site] += fraction * (sampleXCoordinates[upperSample][site] - xCoordinates[site]);
                yCoordinates[site] += fraction * (sampleYCoordinates[upperSample][site] - yCoordinates[site]);
            }
        }
        return new float[][]{xCoordinates, yCoordinates};
    }
}
