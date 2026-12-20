package org.glitchlab.api.generation;

import java.util.Objects;
import org.glitchlab.internal.KeyframeMath;

/**
 * A specified value at one instant in a temporal configuration, not an image frame.
 * The interpolation mode describes how to reach the next keyframe's value; the last
 * keyframe has no following interval. The consuming curve validates its own value domain.
 * @param seconds finite, nonnegative event-local time in seconds
 * @param value non-null specified value; callers must supply immutable values
 * @param transitionModeToNext interpolation mode for the following interval
 * @param <T> value type
 */
public record Keyframe<T>(double seconds, T value, InterpolationMode transitionModeToNext) {
    /**
     * Validates the time and presence of the value and interpolation mode.
     * See the developer guide, "Temporal curve utilities — Shared keyframe evaluation".
     * @throws IllegalArgumentException if time is negative or nonfinite
     * @throws NullPointerException if value or interpolation mode is null
     */
    public Keyframe {
        KeyframeMath.validateKeyframeTime(seconds);
        Objects.requireNonNull(value, "value");
        Objects.requireNonNull(transitionModeToNext, "transitionModeToNext");
    }
}
