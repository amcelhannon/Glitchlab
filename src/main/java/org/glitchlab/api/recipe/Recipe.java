package org.glitchlab.api.recipe;

import java.util.List;
import java.util.Objects;
import org.glitchlab.api.stack.EffectStack;

/**
 * Immutable resolved configuration, independent of media providers and prepared geometry.
 * Output time drives all effects. Only source-media time stops during a source pause.
 * A still source always samples time zero, even for an animated recipe.
 * @param sourceId logical identifier of the main source
 * @param stack ordered effect configurations
 * @param durationSeconds finite nonnegative output duration; both endpoints are valid
 * @param sourcePauses ordered nonoverlapping pauses in output time
 */
public record Recipe(String sourceId, EffectStack stack, double durationSeconds,
                     List<SourcePause> sourcePauses) {
    /**
     * Validates output bounds and snapshots the pause list; source durations are checked
     * by the coordinator once logical identifiers have been resolved.
     * @param sourceId nonblank logical main source identifier
     * @param stack immutable ordered effect configuration
     * @param durationSeconds finite nonnegative output duration
     * @param sourcePauses ordered nonoverlapping pauses within the output duration
     * @throws IllegalArgumentException if a time, identifier or pause order is invalid
     * @throws NullPointerException if an object argument or pause is null
     */
    public Recipe {
        Objects.requireNonNull(sourceId, "sourceId");
        Objects.requireNonNull(stack, "stack");
        sourcePauses = List.copyOf(sourcePauses);
        if (sourceId.isBlank() || !Double.isFinite(durationSeconds) || durationSeconds < 0) {
            throw new IllegalArgumentException("Recipe source and output duration must be valid");
        }
        double previousEnd = 0;
        for (SourcePause pause : sourcePauses) {
            if (pause.startSeconds() < previousEnd || pause.endSeconds() > durationSeconds) {
                throw new IllegalArgumentException("Source pauses must be ordered, nonoverlapping and within output duration");
            }
            previousEnd = pause.endSeconds();
        }
    }

    /**
     * Configures a single output frame at time zero with no source pauses.
     * @param sourceId logical source identifier
     * @param stack ordered effect configuration
     */
    public Recipe(String sourceId, EffectStack stack) {
        this(sourceId, stack, 0, List.of());
    }

    /**
     * Returns the elapsed playing time of the main source, excluding the portions
     * of pauses that have elapsed. Summing playing intervals directly avoids
     * subtracting nearly equal large accumulated durations. A pause holds the frame
     * at its start, including at its end; playback then continues without a jump.
     * For a still source the coordinator uses zero instead of this playing time.
     * Time arithmetic uses the configured binary64 values; no rounding to frame
     * indices or tolerance-based extension of the source duration is performed.
     * @param outputTimeSeconds output time within the inclusive recipe duration
     * @return nonnegative elapsed source playing time
     * @throws IllegalArgumentException if output time is outside the recipe
     */
    public double calculateSourceTimeAtOutputTime(double outputTimeSeconds) {
        if (!Double.isFinite(outputTimeSeconds) || outputTimeSeconds < 0
                || outputTimeSeconds > durationSeconds) {
            throw new IllegalArgumentException("Output time must be within the recipe duration");
        }
        double playingTime = 0;
        double previousEnd = 0;
        for (SourcePause pause : sourcePauses) {
            if (outputTimeSeconds <= pause.startSeconds()) break;
            playingTime += pause.startSeconds() - previousEnd;
            if (outputTimeSeconds <= pause.endSeconds()) return playingTime;
            previousEnd = pause.endSeconds();
        }
        return playingTime + (outputTimeSeconds - previousEnd);
    }

    /**
     * Positive-length interval during which the main source clock is stopped.
     * Adjacent intervals are allowed; effects continue using output time.
     * @param startSeconds finite nonnegative output start time
     * @param endSeconds finite output end time strictly after the start
     */
    public record SourcePause(double startSeconds, double endSeconds) {
        /**
         * Validates the interval itself; the recipe validates its placement.
         * @param startSeconds output start time
         * @param endSeconds output end time
         * @throws IllegalArgumentException if interval bounds are invalid
         */
        public SourcePause {
            if (!Double.isFinite(startSeconds) || !Double.isFinite(endSeconds)
                    || startSeconds < 0 || endSeconds <= startSeconds) {
                throw new IllegalArgumentException("Source pause must have finite, positive duration");
            }
        }
    }
}
