package org.glitchlab.app;

import org.glitchlab.api.generation.ActivationCurve;
import org.glitchlab.api.generation.Keyframe;
import org.glitchlab.api.generation.InterpolationMode;

import java.util.ArrayList;
import java.util.List;

/**
 * Constructs the guided morph workflow's optional native activation presets.
 * These are configuration conveniences, not a separate scheduler or renderer.
 * The ordinary recipe execution path evaluates their immutable activation curves.
 */
final class MorphActivationPresets {
    /** Fraction of each movement reserved for each smooth endpoint ramp. */
    private static final double MOVEMENT_RAMP_FRACTION = .2;

    /** Supported guided activation choices, in menu order. */
    enum Preset {
        /** Full native activation throughout playback. */
        THROUGHOUT,
        /** Smooth activation during forward and return movements only. */
        MOVEMENT,
        /** Full native activation while holding at the target. */
        TARGET,
        /** Smooth activation during the return movement only. */
        RETURN
    }

    /** Utility class; not instantiated. */
    private MorphActivationPresets() { }

    /**
     * Creates an ordinary effect activation curve for the guided morph recipe.
     * Playback consists of a forward journey, an optional target hold and an optional return.
     * A forward-only target curve remains fully active from the target endpoint onward.
     * A returning morph needs a nonzero hold for a target-only interval.
     * The returned curve is evaluated by the shared effect step factory, not by this preset generator.
     *
     * @param preset portion of playback during which the effect should be active
     * @param forwardDurationSeconds forward journey duration in seconds
     * @param holdDurationSeconds target hold duration in seconds
     * @param returnDurationSeconds return journey duration in seconds; zero means no return
     * @return activation curve expressed in seconds from the beginning of playback
     * @throws IllegalArgumentException if the chosen preset requires a missing playback
     *         interval or the resulting keyframes violate the activation curve's constraints
     */
    static ActivationCurve createActivationCurve(Preset preset, double forwardDurationSeconds,
            double holdDurationSeconds, double returnDurationSeconds) {
        double returnStartSeconds = forwardDurationSeconds + holdDurationSeconds;
        double endSeconds = returnStartSeconds + returnDurationSeconds;
        var keyframes = new ArrayList<Keyframe<Double>>();
        switch (preset) {
            case THROUGHOUT -> { return ActivationCurve.FULL_ACTIVATION; }
            case MOVEMENT -> {
                appendMovementActivationKeyframes(keyframes, 0, forwardDurationSeconds);
                if (returnDurationSeconds > 0) appendMovementActivationKeyframes(keyframes, returnStartSeconds, endSeconds);
            }
            case TARGET -> {
                if (returnDurationSeconds > 0 && holdDurationSeconds == 0) {
                    throw new IllegalArgumentException("Target-only timing requires a target hold when returning");
                }
                keyframes.add(new Keyframe<>(0, 0.0, InterpolationMode.HOLD));
                keyframes.add(new Keyframe<>(forwardDurationSeconds, 1.0, InterpolationMode.HOLD));
                if (returnDurationSeconds > 0) keyframes.add(new Keyframe<>(returnStartSeconds, 0.0, InterpolationMode.HOLD));
            }
            case RETURN -> {
                if (returnDurationSeconds == 0) {
                    throw new IllegalArgumentException("Return-only timing requires a return journey");
                }
                keyframes.add(new Keyframe<>(0, 0.0, InterpolationMode.HOLD));
                appendMovementActivationKeyframes(keyframes, returnStartSeconds, endSeconds);
            }
        }
        return new ActivationCurve(keyframes);
    }

    /**
     * Appends a shared smooth fade-in, hold and fade-out curve for one morph movement.
     * The morph-specific ramp fraction selects the timing; ActivationCurve constructs
     * and validates the actual activation keyframes. Adjacent movements share a single
     * zero-strength boundary with the new movement's transition mode.
     * See the developer guide, "Morph activation presets".
     * @param keyframes mutable ordered destination list; its last keyframe must not
     *                  occur after the movement start
     * @param startTimeSeconds movement start in seconds from the beginning of playback
     * @param endTimeSeconds movement end in seconds; strictly after the start
     * @throws IllegalArgumentException if the movement cannot form distinct ramp times
     */
    private static void appendMovementActivationKeyframes(List<Keyframe<Double>> keyframes,
            double startTimeSeconds, double endTimeSeconds) {
        double rampDurationSeconds = (endTimeSeconds - startTimeSeconds) * MOVEMENT_RAMP_FRACTION;
        var movementCurve = ActivationCurve.createFadeInHoldFadeOut(startTimeSeconds,
                startTimeSeconds + rampDurationSeconds, endTimeSeconds - rampDurationSeconds, endTimeSeconds);
        // Adjacent intervals share a zero-strength keyframe. The new interval supplies its mode.
        if (!keyframes.isEmpty() && keyframes.getLast().seconds() == startTimeSeconds) {
            keyframes.removeLast();
        }
        keyframes.addAll(movementCurve.keyframes());
    }
}
