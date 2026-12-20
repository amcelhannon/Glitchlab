package org.glitchlab.api.morph;

import org.glitchlab.internal.ImageSupport;
import org.glitchlab.internal.morph.MorphTrajectory;
import org.glitchlab.internal.morph.MorphLimits;
import org.glitchlab.internal.morph.VoronoiRaster;
import org.glitchlab.internal.morph.PreparedImagesForMorphing;

import java.awt.image.BufferedImage;
import java.util.Arrays;

/**
 * An immutable, prepared Voronoi morph, ready for repeated rendering without
 * repeating color assignment or motion simulation. Each render owns its ARGB
 * output; unmodified plans can be sampled concurrently and in any order.
 * Pixel-rearrangement inspiration: Spu7Nix's obamify (MIT; see VoronoiMorph).
 * See the developer guide, "Voronoi morph — prepared plans and endpoint rendering".
 */
public final class VoronoiMorphPlan {
    /** Immutable settings defining physical preparation. */
    private final VoronoiMorphParameters parameters;
    /** Deterministic assignment preparation seed. */
    private final long seed;
    /** Immutable position samples in source-site order. */
    private final MorphTrajectory trajectory;
    /** Source reference width in output pixels, independent of the cell grid. */
    private final int outputWidth;
    /** Source reference height in output pixels, independent of the cell grid. */
    private final int outputHeight;
    /** Target-indexed permutation used for direct endpoint expansion. */
    private final int[] sourceIndicesByTarget;
    /** Captured source cell colors in source-site order. */
    private final int[] sourceColors;

    /**
     * Stores a prepared trajectory and snapshots both arrays. The preparation
     * factory has already checked the output budget and prepared the permutation;
     * this constructor does not repeat those validations or the simulation.
     * See the developer guide, "Voronoi morph — prepared plans and endpoint rendering".
     * @param parameters validated preparation settings
     * @param seed seed used for assignment preparation
     * @param trajectory immutable trajectory for the prepared grid
     * @param outputWidth validated source reference width in pixels
     * @param outputHeight validated source reference height in pixels
     * @param sourceIndicesByTarget permutation mapping each target cell to a source site
     * @param sourceColors packed ARGB colors in source site order
     */
    VoronoiMorphPlan(VoronoiMorphParameters parameters, long seed, MorphTrajectory trajectory,
                     int outputWidth, int outputHeight, int[] sourceIndicesByTarget, int[] sourceColors) {
        this.parameters = parameters;
        this.seed = seed;
        this.trajectory = trajectory;
        this.outputWidth = outputWidth;
        this.outputHeight = outputHeight;
        this.sourceIndicesByTarget = sourceIndicesByTarget.clone();
        this.sourceColors = sourceColors.clone();
    }

    /** Returns the settings defining the physical plan.
     * @return immutable settings used to prepare this plan
     */
    public VoronoiMorphParameters parameters() { return parameters; }

    /** Identifies the deterministic seed that produced the assignment.
     * @return seed used to prepare this plan's assignment
     */
    public long seed() { return seed; }

    /** Reads the horizontal dimension of the physical trajectory.
     * @return prepared grid width in cells, independent of output resolution
     */
    public int gridWidth() { return trajectory.width(); }

    /** Reads the vertical dimension of the physical trajectory.
     * @return prepared grid height in cells, independent of output resolution
     */
    public int gridHeight() { return trajectory.height(); }

    /**
     * Returns the validated source reference width retained during preparation.
     * @return rendered width in pixels
     */
    public int outputWidth() { return outputWidth; }

    /**
     * Returns the validated source reference height retained during preparation.
     * @return rendered height in pixels
     */
    public int outputHeight() { return outputHeight; }

    /** Exposes the destination permutation without sharing mutable storage.
     * @return independent copy of the target-cell-indexed array of source site indices
     */
    public int[] copySourceIndicesByTarget() { return sourceIndicesByTarget.clone(); }

    /**
     * Renders the prepared source arrangement, an intermediate motion sample, or
     * the source colors rearranged toward the target. Does not repeat preparation.
     * See the developer guide, "Voronoi morph — prepared plans and endpoint rendering".
     * @param progress normalized morph progress in [0, 1], not elapsed seconds
     * @return independently owned TYPE_INT_ARGB frame
     * @throws IllegalArgumentException if progress is nonfinite or outside [0, 1]
     */
    public BufferedImage renderAtProgress(double progress) {
        return renderAtProgressWithCellColors(progress, outputWidth(), outputHeight(), sourceColors);
    }

    /**
     * Renders the existing plan at an explicitly requested resolution. The exact
     * source aspect ratio must be retained (integer rounding is the caller's choice
     * only when it preserves that ratio). Grid resolution, assignment, sampled
     * colors and physical trajectory remain unchanged.
     * @param progress normalized morph progress in [0, 1]
     * @param width positive output width in pixels
     * @param height positive output height in pixels
     * @return independently owned ARGB frame at the requested dimensions
     * @throws IllegalArgumentException if progress, dimensions, aspect ratio or allocation budget is invalid
     */
    public BufferedImage renderAtProgress(double progress, int width, int height) {
        MorphLimits.validateAndCountOutputPixels(width, height);
        if ((long) width * outputHeight != (long) height * outputWidth) {
            throw new IllegalArgumentException("Output dimensions must preserve the source aspect ratio");
        }
        return renderAtProgressWithCellColors(progress, width, height, sourceColors);
    }

    /**
     * Renders the prepared geometry with current colors fitted to the source grid.
     * The caller has already checked that the incoming frame matches the prepared
     * output dimensions. Sampling copies exact ARGB when the input matches the grid;
     * otherwise it uses the same bicubic independent-axis fit as source preparation.
     * Row-major samples replace colors by source-site index, not by the sites' moving
     * positions. The input is never retained, and the plan's geometry and captured
     * colors remain unchanged. Fixed-image rendering uses renderAtProgress instead.
     * See the developer guide, "Voronoi morph — prepared composition".
     * @param input incoming same-sized image, borrowed read-only for this call
     * @param progress normalized morph progress in [0, 1]
     * @return independently owned source-sized TYPE_INT_ARGB frame
     * @throws IllegalArgumentException if progress is invalid
     */
    BufferedImage renderAtProgressWithLiveColors(BufferedImage input, double progress) {
        var sampled = PreparedImagesForMorphing.fitImageToGrid(input, gridWidth(), gridHeight(),
                VoronoiMorphParameters.Fit.STRETCH);
        int[] colors = ImageSupport.getWritableARGBPixels(sampled);
        return renderAtProgressWithCellColors(progress, outputWidth(), outputHeight(), colors);
    }

    /**
     * At an endpoint, the sites are exactly at grid-cell centers. When both output
     * axes share a positive integer scale s, each output center maps to a point
     * strictly inside its corresponding grid cell: (pixel + 0.5) / s cannot be an
     * integer. Its unique nearest site is therefore the cell center, and direct
     * row expansion is pixel-equivalent to the general nearest-site search.
     * At the target endpoint the inverse assignment selects that cell's source color.
     * Other dimensions can place output centers on cell boundaries, so they use the
     * general search with its lowest-source-index tie rule even at endpoints.
     * See the developer guide, "Voronoi morph — prepared plans and endpoint rendering".
     * @param progress normalized morph progress
     * @param width requested output width in pixels
     * @param height requested output height in pixels
     * @param colors packed ARGB values in source-site order, borrowed read-only
     * @return independently owned output image
     * @throws IllegalArgumentException if progress or output dimensions are invalid
     */
    private BufferedImage renderAtProgressWithCellColors(double progress, int width, int height, int[] colors) {
        int scale = width / gridWidth();
        if ((progress == 0 || progress == 1) && scale > 0
                && (long) gridWidth() * scale == width && (long) gridHeight() * scale == height) {
            return renderEndpoint(progress == 1, scale, colors);
        }
        float[][] sites = trajectory.interpolatePositionsAtProgress(progress);
        return VoronoiRaster.renderToDimensions(gridWidth(), gridHeight(), width, height,
                colors, sites[0], sites[1]);
    }

    /**
     * Fills the first pixel row of each grid row with constant-color runs, then
     * copies it into the remaining rows of the same cells. No sites or search index are allocated.
     * See the developer guide, "Voronoi morph — prepared plans and endpoint rendering".
     * @param targetArrangement true for the rearranged source colors, false for the original arrangement
     * @param scale positive integer output pixels per grid cell along each axis
     * @param colors packed ARGB colors in source-site order
     * @return independently owned TYPE_INT_ARGB endpoint frame
     */
    private BufferedImage renderEndpoint(boolean targetArrangement, int scale, int[] colors) {
        int gridWidth = gridWidth();
        int gridHeight = gridHeight();
        int outputWidth = gridWidth * scale;
        BufferedImage output = new BufferedImage(outputWidth, gridHeight * scale, BufferedImage.TYPE_INT_ARGB);
        int[] pixels = ImageSupport.getWritableARGBPixels(output);
        for (int row = 0; row < gridHeight; row++) {
            int firstPixelRowStart = row * scale * outputWidth;
            for (int column = 0; column < gridWidth; column++) {
                int cellIndex = row * gridWidth + column;
                int sourceIndex = targetArrangement ? sourceIndicesByTarget[cellIndex] : cellIndex;
                int runStart = firstPixelRowStart + column * scale;
                Arrays.fill(pixels, runStart, runStart + scale, colors[sourceIndex]);
            }
            for (int repeat = 1; repeat < scale; repeat++) {
                System.arraycopy(pixels, firstPixelRowStart,
                        pixels, firstPixelRowStart + repeat * outputWidth, outputWidth);
            }
        }
        return output;
    }
}
