package org.glitchlab.api.generation;

import java.util.List;

import org.glitchlab.internal.KeyframeMath;
import org.glitchlab.internal.ParameterValidation;

/**
 * Immutable envelope of normalized native effect strength over event-local time.
 * Each keyframe selects the interpolation for the interval that follows it.
 * The curve provides strength values, not rendered images or opacity crossfades;
 * an EffectParameterPolicy determines how the strength modifies effect parameters.
 * @param keyframes nonempty, strictly time-ordered activation keyframes; the constructor stores
 *                  an unmodifiable copy, returned by the record-generated keyframes() accessor
 */
public record ActivationCurve(List<Keyframe<Double>> keyframes) {
    /** Shared immutable default for effects that are active throughout. */
    public static final ActivationCurve FULL_ACTIVATION = new ActivationCurve(
            List.of(new Keyframe<>(0, 1.0, InterpolationMode.HOLD)));

    /**
     * Creates a curve from an ordered, immutable snapshot of targets.
     * See the developer guide, "Generation and temporal mathematics — ActivationCurve".
     * @param keyframes nonempty list in strictly increasing time order
     * @throws IllegalArgumentException if the list is empty, times are not strictly increasing, or a strength is outside [0, 1]
     * @throws NullPointerException if the list or any keyframe is null
     */
    public ActivationCurve {
        keyframes = List.copyOf(keyframes);
        KeyframeMath.validateOrderedTimes(keyframes);
        for (var keyframe : keyframes) {
            if (!ParameterValidation.isNormalizedValue(keyframe.value())) {
                throw new IllegalArgumentException("Invalid activation keyframe");
            }
        }
    }

    /**
     * Creates a smooth rise from zero to full native activation, holding the endpoint
     * strengths before and after the fade. Uses the shared smoothstep interpolation.
     * See the developer guide, "Generation and temporal mathematics — ActivationCurve".
     * @param startTimeSeconds finite, nonnegative event-local start time in seconds
     * @param endTimeSeconds finite end time in seconds, strictly after the start
     * @return immutable activation curve
     * @throws IllegalArgumentException if times are invalid or not strictly increasing
     */
    public static ActivationCurve createFadeIn(double startTimeSeconds, double endTimeSeconds) {
        return new ActivationCurve(List.of(
                new Keyframe<>(startTimeSeconds, 0.0, InterpolationMode.SMOOTH),
                new Keyframe<>(endTimeSeconds, 1.0, InterpolationMode.HOLD)));
    }

    /**
     * Creates a smooth fall from full to zero native activation, holding the endpoint
     * strengths before and after the fade. Uses the shared smoothstep interpolation.
     * See the developer guide, "Generation and temporal mathematics — ActivationCurve".
     * @param startTimeSeconds finite, nonnegative event-local start time in seconds
     * @param endTimeSeconds finite end time in seconds, strictly after the start
     * @return immutable activation curve
     * @throws IllegalArgumentException if times are invalid or not strictly increasing
     */
    public static ActivationCurve createFadeOut(double startTimeSeconds, double endTimeSeconds) {
        return new ActivationCurve(List.of(
                new Keyframe<>(startTimeSeconds, 1.0, InterpolationMode.SMOOTH),
                new Keyframe<>(endTimeSeconds, 0.0, InterpolationMode.HOLD)));
    }

    /**
     * Creates a smooth fade from zero to full activation, a full-strength hold,
     * and a smooth fade back to zero. A zero-duration hold uses a single peak
     * keyframe with a smooth transition to the final zero-strength keyframe.
     * No artistic durations are imposed; the caller selects all four times.
     * See the developer guide, "Generation and temporal mathematics — ActivationCurve".
     * @param fadeInStartSeconds finite, nonnegative event-local time in seconds
     * @param fadeInEndSeconds finite end of the rise, strictly after its start
     * @param fadeOutStartSeconds finite start of the fall, at or after the end of the rise
     * @param fadeOutEndSeconds finite end of the fall, strictly after its start
     * @return immutable activation curve, zero before and after the specified interval
     * @throws IllegalArgumentException if times are invalid or the intervals overlap
     */
    public static ActivationCurve createFadeInHoldFadeOut(double fadeInStartSeconds,
            double fadeInEndSeconds, double fadeOutStartSeconds, double fadeOutEndSeconds) {
        if (fadeInEndSeconds == fadeOutStartSeconds) {
            return new ActivationCurve(List.of(
                    new Keyframe<>(fadeInStartSeconds, 0.0, InterpolationMode.SMOOTH),
                    new Keyframe<>(fadeInEndSeconds, 1.0, InterpolationMode.SMOOTH),
                    new Keyframe<>(fadeOutEndSeconds, 0.0, InterpolationMode.HOLD)));
        }
        return new ActivationCurve(List.of(
                new Keyframe<>(fadeInStartSeconds, 0.0, InterpolationMode.SMOOTH),
                new Keyframe<>(fadeInEndSeconds, 1.0, InterpolationMode.HOLD),
                new Keyframe<>(fadeOutStartSeconds, 1.0, InterpolationMode.SMOOTH),
                new Keyframe<>(fadeOutEndSeconds, 0.0, InterpolationMode.HOLD)));
    }

    /**
     * Returns the normalized native activation strength at the requested time. Finite times
     * outside the keyframe interval retain the nearest endpoint strength.
     * See the developer guide, "Generation and temporal mathematics — ActivationCurve".
     * @param seconds event-local time in seconds, including times outside the curve
     * @return normalized activation strength in [0, 1], not an opacity or pixel value
     * @throws IllegalArgumentException if time is not finite
     */
    public double evaluateActivationStrengthAtTime(double seconds) {
        return KeyframeMath.evaluateNormalizedValueAt(keyframes, seconds);
    }

}
