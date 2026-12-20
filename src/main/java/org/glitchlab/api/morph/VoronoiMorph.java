package org.glitchlab.api.morph;

import org.glitchlab.internal.morph.ColorAssignment;
import org.glitchlab.internal.morph.MorphTrajectory;
import org.glitchlab.internal.morph.MorphLimits;
import org.glitchlab.internal.morph.PreparedImagesForMorphing;
import java.awt.image.BufferedImage;
import java.util.Objects;

/** In-memory preparation of an independently renderable morph. Inspired by Spu7Nix's
 * obamify (https://github.com/Spu7Nix/obamify, MIT, copyright 2025 Spu7Nix).
 * Neither input is modified or retained. */
public final class VoronoiMorph {
    /** Number of fixed simulation intervals in the accepted physical trajectory. */
    private static final int SIMULATION_STEPS = 120;
    /** Two float coordinates per site at each stored simulation sample, including time zero. */
    private static final long COORDINATES_PER_CELL = 2L * (SIMULATION_STEPS + 1);
    /** Default ceiling on attempted assignment refinements. */
    private static final long DEFAULT_REFINEMENT_LIMIT = 10_000_000L;
    /** Prevents instantiation of this preparation utility. */
    private VoronoiMorph() { }

    /**
     * Prepares an independent morph using the default refinement work ceiling.
     * @param source image supplying initial cell colors, borrowed read-only
     * @param target image supplying desired destination colors, borrowed read-only
     * @param parameters validated physical preparation settings
     * @param seed deterministic assignment seed
     * @return independently prepared, immutable morph plan
     * @throws IllegalArgumentException if a resource limit is exceeded
     * @throws NullPointerException if an image or parameters is null
     */
    public static VoronoiMorphPlan prepareMorphPlan(BufferedImage source, BufferedImage target,
                                          VoronoiMorphParameters parameters, long seed) {
        return prepareMorphPlan(source, target, parameters, seed, DEFAULT_REFINEMENT_LIMIT);
    }

    /**
     * Prepares source/target sampling, color assignment and the physical trajectory once.
     * Checks the existing resource ceilings before allocating the expensive trajectory.
     * See the developer guide, "Voronoi preparation, assignment and motion — VoronoiMorph".
     * @param source image supplying initial colors and grid dimensions
     * @param target image supplying desired destination colors
     * @param parameters physical preparation settings
     * @param seed deterministic assignment seed
     * @param maxRefinementAttempts nonnegative ceiling on refinement attempts
     * @return independently prepared immutable plan retaining no input image storage
     * @throws IllegalArgumentException if a work or allocation ceiling is exceeded
     * @throws NullPointerException if an image or parameters is null
     */
    public static VoronoiMorphPlan prepareMorphPlan(BufferedImage source, BufferedImage target,
                                          VoronoiMorphParameters parameters, long seed,
                                          long maxRefinementAttempts) {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(parameters, "parameters");
        if (maxRefinementAttempts < 0) throw new IllegalArgumentException("Refinement attempt limit must be nonnegative");
        // Output resolution is independent of the potentially reduced simulation grid.
        MorphLimits.validateAndCountOutputPixels(source.getWidth(), source.getHeight());
        var dimensions = PreparedImagesForMorphing.calculateGridDimensions(
                source.getWidth(), source.getHeight(), parameters.cellBudget());
        int gridWidth = dimensions.width();
        int gridHeight = dimensions.height();
        validateAndCountGridCells(gridWidth, gridHeight, parameters, maxRefinementAttempts);
        var images = PreparedImagesForMorphing.fitImagesToCellGrid(source, target, parameters.cellBudget(),
                parameters.fit());
        int[] assignment = ColorAssignment.assignSourceCellsToTargets(images.source(), images.target(),
                parameters.strategy(), seed,
                parameters.proximity(), parameters.swapsPerCell());
        var trajectory = MorphTrajectory.simulateMorphTrajectory(gridWidth, gridHeight, assignment, SIMULATION_STEPS,
                new MorphTrajectory.MotionMultipliers(parameters.attraction(), parameters.repulsion(),
                        parameters.alignment()));
        return new VoronoiMorphPlan(parameters, seed, trajectory, source.getWidth(), source.getHeight(), assignment,
                images.source().getRGB(0, 0, gridWidth, gridHeight, null, 0, gridWidth));
    }

    /**
     * Counts retained primitive array payload before allocating a plan.
     * Each source site retains two float coordinates for each of the initial and
     * simulated samples, one target-to-source int index and one captured ARGB int.
     * There are 121 samples (the initial position plus 120 simulation steps), so each
     * cell retains 2 * 121 * Float.BYTES + 2 * Integer.BYTES = 976 bytes. The same grid
     * and per-plan guards are used for preflight and actual preparation. Inactive
     * intervals do not reduce the estimate because the plan supports later arbitrary seeks.
     * Object/array headers, provider buffers, temporary fitting and simulation data,
     * and render workspaces are excluded; this is an exact primitive payload count
     * for the current layout, not a measured JVM heap requirement.
     * @param width source width in pixels
     * @param height source height in pixels
     * @param parameters fixed morph preparation settings
     * @return retained primitive array payload in bytes
     * @throws IllegalArgumentException if dimensions or the trajectory ceiling are invalid
     */
    static long calculateRetainedBytes(int width, int height, VoronoiMorphParameters parameters) {
        MorphLimits.validateAndCountOutputPixels(width, height);
        var grid = PreparedImagesForMorphing.calculateGridDimensions(width, height, parameters.cellBudget());
        long cells = validateAndCountGridCells(grid.width(), grid.height(), parameters, DEFAULT_REFINEMENT_LIMIT);
        return cells * (COORDINATES_PER_CELL * Float.BYTES + 2L * Integer.BYTES);
    }

    /**
     * Counts grid cells and checks the same physical allocation and refinement limits during preflight
     * and actual preparation. The trajectory ceiling bounds the cell count before
     * the refinement product is formed, so multiplying by an int cannot overflow long.
     * @param gridWidth prepared grid width in cells
     * @param gridHeight prepared grid height in cells
     * @param parameters physical preparation settings
     * @param maxRefinementAttempts allowed number of proposed swaps
     * @return validated grid cell count
     * @throws IllegalArgumentException if a resource ceiling is exceeded
     */
    private static long validateAndCountGridCells(int gridWidth, int gridHeight,
            VoronoiMorphParameters parameters, long maxRefinementAttempts) {
        long cells = (long) gridWidth * gridHeight;
        if (cells > MorphLimits.trajectoryCoordinateLimit() / COORDINATES_PER_CELL) {
            throw new IllegalArgumentException("Trajectory budget exceeded; reduce cell budget");
        }
        if (cells * parameters.swapsPerCell() > maxRefinementAttempts) {
            throw new IllegalArgumentException("Refinement attempt budget exceeded; reduce swaps per cell or explicitly increase the work limit");
        }
        return cells;
    }

}
