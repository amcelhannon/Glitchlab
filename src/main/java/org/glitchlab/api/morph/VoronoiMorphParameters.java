package org.glitchlab.api.morph;

import java.util.Objects;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.internal.ParameterValidation;

/**
 * Configures preparation of a two-image Voronoi morph. The source supplies
 * the cell colors; the target supplies the desired arrangement.
 * Preparation settings do not control playback duration or output resolution.
 *
 * @param cellBudget maximum number of cells in the prepared source grid
 * @param fit how the target is fitted to the prepared source grid
 * @param strategy order in which target cells are assigned source colors
 * @param proximity weight of squared spatial distance in matching, in [0, 1]
 * @param swapsPerCell number of proposed refinement swaps per cell, zero to disable
 * @param attraction positive reference-path attraction multiplier, at most 2
 * @param repulsion local separation force multiplier, in [0, 2]
 * @param alignment local velocity alignment multiplier, in [0, 2]
 */
public record VoronoiMorphParameters(
            @ParameterInfo(description = "Maximum number of prepared source grid cells.",
                    unit = "cells",
                    minimum = MINIMUM_CELL_BUDGET,
                    technicalNote = "Preparation also checks image-dependent allocation limits.")
            int cellBudget,
            @ParameterInfo(description = "How the target fits the source grid.")
            Fit fit,
            @ParameterInfo(description = "Target assignment priority policy.")
            Strategy strategy,
            @ParameterInfo(description = "Weight of squared spatial distance in color matching.",
                    unit = "fraction",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE)
            double proximity,
            @ParameterInfo(description = "Proposed refinement swaps per cell; zero disables refinement.",
                    unit = "swaps per cell",
                    minimum = MINIMUM_SWAPS_PER_CELL,
                    technicalNote = "Preparation also checks refinement work limits.")
            int swapsPerCell,
            @ParameterInfo(description = "Attraction toward the reference path.",
                    unit = "dimensionless multiplier",
                    minimum = MINIMUM_MOTION_MULTIPLIER, minimumInclusive = false, maximum = MAX_MOTION_MULTIPLIER)
            double attraction,
            @ParameterInfo(description = "Local separation force; zero disables it.",
                    unit = "dimensionless multiplier",
                    minimum = MINIMUM_MOTION_MULTIPLIER, maximum = MAX_MOTION_MULTIPLIER)
            double repulsion,
            @ParameterInfo(description = "Local velocity alignment; zero disables it.",
                    unit = "dimensionless multiplier",
                    minimum = MINIMUM_MOTION_MULTIPLIER, maximum = MAX_MOTION_MULTIPLIER)
            double alignment) {
    // Default preparation settings. Allocation limits are enforced separately.
    private static final int DEFAULT_CELL_BUDGET = 12_000;
    private static final int DEFAULT_SWAPS_PER_CELL = 32;

    private static final double DEFAULT_PROXIMITY = 0.025;
    private static final double DEFAULT_ATTRACTION = 1.0;
    private static final double DEFAULT_REPULSION = 1.5;
    private static final double DEFAULT_ALIGNMENT = 0.6;
    // Existing technical bound on dimensionless motion multipliers.
    private static final int MINIMUM_CELL_BUDGET = 1;
    private static final int MINIMUM_SWAPS_PER_CELL = 0;
    private static final double MINIMUM_MOTION_MULTIPLIER = 0.0;
    private static final double MAX_MOTION_MULTIPLIER = 2.0;

    /** Target image fitting policies. */
    public enum Fit {
        /** Preserve aspect ratio and crop excess around the center. */
        CENTER_CROP,
        /** Scale each axis independently to fill the grid. */
        STRETCH,
        /** Preserve aspect ratio and leave uncovered areas transparent. */
        PAD
    }

    /** Target assignment priority policies; none guarantees global optimality. */
    public enum Strategy {
        /** Prioritize target cells in seeded random order. */
        RANDOM,
        /** Prioritize target cells with greater local color contrast. */
        CONTRAST,
        /** Use seeded random priorities weighted by local contrast. */
        WEIGHTED_RANDOM,
        /** Prioritize target colors that are scarce in the source. */
        COLOR_SCARCITY,
        /** Combine contrast and color scarcity in seeded weighted priorities. */
        HYBRID
    }

    /**
     * Creates the default artistic settings and resource limits.
     * Actual allocation and work limits are checked during preparation.
     * See the developer guide, "Voronoi preparation, assignment and motion — VoronoiMorphParameters".
     * @return independent immutable parameter record
     */
    public static VoronoiMorphParameters defaults() {
        return new VoronoiMorphParameters(DEFAULT_CELL_BUDGET,
                Fit.CENTER_CROP, Strategy.HYBRID, DEFAULT_PROXIMITY, DEFAULT_SWAPS_PER_CELL,
                DEFAULT_ATTRACTION, DEFAULT_REPULSION, DEFAULT_ALIGNMENT);
    }

    /**
     * Validates the configured grid, fitting policy, assignment and motion controls.
     * These are technical ranges, not artistic recommendations. A valid record
     * can still exceed the resource limits for particular input images.
     * See the developer guide, "Voronoi preparation, assignment and motion — VoronoiMorphParameters".
     * @throws NullPointerException if fit or strategy is null
     * @throws IllegalArgumentException if a numerical setting is outside its technical range
     */
    public VoronoiMorphParameters {
        Objects.requireNonNull(fit, "fit");
        Objects.requireNonNull(strategy, "strategy");
        if (cellBudget < MINIMUM_CELL_BUDGET) {
            throw new IllegalArgumentException("Cell budget must be positive");
        }
        if (swapsPerCell < MINIMUM_SWAPS_PER_CELL) {
            throw new IllegalArgumentException("Swaps per cell must be nonnegative");
        }
        ParameterValidation.validateNormalizedValue(proximity, "Proximity");
        if (!Double.isFinite(attraction) || attraction <= MINIMUM_MOTION_MULTIPLIER || attraction > MAX_MOTION_MULTIPLIER) {
            throw new IllegalArgumentException("Attraction must be in (0, 2]");
        }
        validateMotionMultiplier(repulsion, "Repulsion");
        validateMotionMultiplier(alignment, "Alignment");
    }

    /**
     * Checks a dimensionless force multiplier that may be zero to disable its force.
     * See the developer guide, "Voronoi preparation, assignment and motion — VoronoiMorphParameters".
     * @param value multiplier to validate
     * @param name setting name used in the error message
     * @throws IllegalArgumentException if value is nonfinite or outside [0, 2]
     */
    private static void validateMotionMultiplier(double value, String name) {
        if (!Double.isFinite(value) || value < MINIMUM_MOTION_MULTIPLIER || value > MAX_MOTION_MULTIPLIER) {
            throw new IllegalArgumentException(name + " must be in [0, 2]");
        }
    }
}
