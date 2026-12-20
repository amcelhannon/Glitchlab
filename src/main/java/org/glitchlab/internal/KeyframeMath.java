package org.glitchlab.internal;

import java.util.List;
import java.util.function.ToDoubleFunction;
import org.glitchlab.api.generation.Keyframe;
import org.glitchlab.api.generation.InterpolationMode;

/**
 * Shared keyframe time, interpolation and rate calculations, independent of value semantics.
 * See the developer guide, "Temporal curve utilities — Keyframe time search".
 */
public final class KeyframeMath {
    /** Prevents instantiation of this stateless utility. */
    private KeyframeMath() {}

    /**
     * Validates a finite, nonnegative keyframe time in seconds.
     * @param seconds event-local keyframe time
     * @throws IllegalArgumentException if the time is negative or not finite
     */
    public static void validateKeyframeTime(double seconds) {
        if (!Double.isFinite(seconds) || seconds < 0) {
            throw new IllegalArgumentException("Invalid keyframe time");
        }
    }

    /**
     * Validates the ordering of an already snapshotted list of keyframes with valid times.
     * See the developer guide, "Temporal curve utilities — Keyframe time search".
     * @param keyframes nonempty list of keyframes
     * @param <T> keyframe value type
     * @throws IllegalArgumentException if the list is empty or times are not strictly increasing
     */
    public static <T> void validateOrderedTimes(List<Keyframe<T>> keyframes) {
        if (keyframes.isEmpty()) throw new IllegalArgumentException("At least one keyframe is required");
        for (int i = 1; i < keyframes.size(); i++) {
            if (keyframes.get(i).seconds() <= keyframes.get(i - 1).seconds()) {
                throw new IllegalArgumentException("Times must strictly increase");
            }
        }
    }

    /**
     * Finds the index of the last keyframe at or before the requested time, clamping to the
     * first index for earlier times. A keyframe at the exact requested time wins.
     * The immutable, random-access list must have strictly increasing, valid times.
     * See the developer guide, "Temporal curve utilities — Keyframe time search".
     * @param keyframes nonempty ordered keyframes
     * @param seconds finite requested time, in seconds (negative queries are permitted)
     * @param <T> keyframe value type
     * @return index in [0, keyframes.size() - 1]
     * @throws IllegalArgumentException if the requested time is not finite
     */
    private static <T> int findKeyframeIndexAtOrBefore(List<Keyframe<T>> keyframes, double seconds) {
        if (!Double.isFinite(seconds)) throw new IllegalArgumentException("Time must be finite");
        int start = 0;
        int end = keyframes.size() - 1;
        if (seconds <= keyframes.get(start).seconds()) return start;
        if (seconds >= keyframes.get(end).seconds()) return end;
        // Invariant: start.time <= seconds < end.time; the upper bound is excluded.
        while (end - start > 1) {
            int middle = start + (end - start) / 2;
            if (keyframes.get(middle).seconds() <= seconds) start = middle;
            else end = middle;
        }
        return start;
    }

    /**
     * Normalizes a time inside a strictly increasing interval. The caller handles clamping
     * and exact keyframe boundaries before invoking this method.
     * See the developer guide, "Temporal curve utilities — Keyframe time search".
     * @param seconds requested time in the interval
     * @param startSeconds finite nonnegative interval start
     * @param endSeconds finite interval end greater than startSeconds
     * @return normalized elapsed time fraction
     */
    private static double calculateIntervalTimeFraction(double seconds, double startSeconds, double endSeconds) {
        return (seconds - startSeconds) / (endSeconds - startSeconds);
    }
    /** Interpolates two values using eased, normalized progress.
     * @param <T> type of value being interpolated
     */
    @FunctionalInterface
    public interface ValueTransition<T> {
        /**
         * Computes a value between two endpoints using the caller-supplied eased fraction.
         * @param from starting value
         * @param to ending value
         * @param progress eased transition fraction in [0, 1]
         * @return value at that fraction
         */
        T apply(T from, T to, double progress);
    }

    /**
     * Evaluates a validated ordered keyframe sequence, preserving exact stored values
     * at boundaries and throughout HOLD intervals. The transition supplies value-specific math.
     * See the developer guide, "Temporal curve utilities — Shared keyframe evaluation".
     * @param keyframes nonempty immutable sequence with strictly increasing times
     * @param seconds finite query time; outside times use the nearest endpoint
     * @param transition interpolation of two values at eased progress
     * @param <T> keyframe value type
     * @return specified or interpolated value
     */
    public static <T> T evaluateValueAt(List<Keyframe<T>> keyframes, double seconds,
            ValueTransition<T> transition) {
        int index = findKeyframeIndexAtOrBefore(keyframes, seconds);
        var start = keyframes.get(index);
        if (index == keyframes.size() - 1 || seconds <= start.seconds()
                || start.transitionModeToNext() == InterpolationMode.HOLD) {
            return start.value();
        }
        var end = keyframes.get(index + 1);
        double fraction = calculateIntervalTimeFraction(seconds, start.seconds(), end.seconds());
        double progress = start.transitionModeToNext().calculateInterpolationProgress(fraction);
        return transition.apply(start.value(), end.value(), progress);
    }

    /**
     * Evaluates a curve whose values have already been validated in [0, 1].
     * Uses the established difference-based interpolation and normalized clamp.
     * See the developer guide, "Temporal curve utilities — Shared keyframe evaluation".
     * @param keyframes immutable ordered normalized values
     * @param seconds finite query time in seconds
     * @return interpolated or exact endpoint value in [0, 1]
     */
    public static double evaluateNormalizedValueAt(List<Keyframe<Double>> keyframes, double seconds) {
        return evaluateValueAt(keyframes, seconds,
                (from, to, progress) -> Math.clamp(InterpolationMath.interpolateLinearly(from, to, progress), 0, 1));
    }

    /**
     * Integrates a continuous scalar extracted from keyframes over [0, seconds].
     * Endpoint values extend before the first and after the last keyframe, as in
     * evaluateValueAt. Each interval contributes elapsed seconds times its average
     * value; the existing interpolation modes supply the average progress.
     * The caller supplies an initial accumulated value, in integral units, so this
     * mathematical resource does not need to know about renderer clocks or frequency.
     * Add contributions in chronological order starting with that value; do not sum
     * them separately and add the initial value later (rounding and overflow differ).
     * See the developer guide, "Temporal curve utilities — Integrated frequency".
     * @param keyframes validated, ordered, nonempty keyframes
     * @param extract extracts a finite scalar that follows the shared interpolation modes
     * @param seconds finite nonnegative event-local elapsed seconds
     * @param initialIntegral initial accumulated value in scalar units times seconds; must be finite
     * @param <T> keyframe value type
     * @return integrated value in scalar units times seconds
     * @throws IllegalArgumentException if time is invalid or a partial sum is not finite
     */
    public static <T> double integrateKeyframeValues(List<Keyframe<T>> keyframes,
            ToDoubleFunction<T> extract, double seconds, double initialIntegral) {
        validateKeyframeTime(seconds);
        var first = keyframes.getFirst();
        double firstValue = extract.applyAsDouble(first.value());
        // The first value also applies before the first keyframe, starting at time zero.
        double integral = initialIntegral;
        integral = addIntegralContribution(integral, firstValue * Math.min(seconds, first.seconds()));
        for (int i = 1; i < keyframes.size() && seconds > keyframes.get(i - 1).seconds(); i++) {
            var start = keyframes.get(i - 1);
            var end = keyframes.get(i);
            // Only integrate the portion of this interval that has elapsed.
            double elapsed = Math.min(seconds, end.seconds()) - start.seconds();
            double fraction = calculateIntervalTimeFraction(Math.min(seconds, end.seconds()), start.seconds(), end.seconds());
            double averageProgress = start.transitionModeToNext().calculateAverageInterpolationProgress(fraction);
            // Integrating the eased blend gives the interval-average scalar, not
            // the scalar at the last elapsed instant. Multiplying by elapsed time gives its area.
            double averageValue = InterpolationMath.interpolateLinearlyWithoutOverflow(
                    extract.applyAsDouble(start.value()), extract.applyAsDouble(end.value()), averageProgress);
            integral = addIntegralContribution(integral, averageValue * elapsed);
        }
        // After the final keyframe, the scalar remains constant.
        var last = keyframes.getLast();
        if (seconds > last.seconds()) {
            integral = addIntegralContribution(integral, extract.applyAsDouble(last.value()) * (seconds - last.seconds()));
        }
        return integral;
    }

    /**
     * Adds an interval's area to the running integral, rejecting nonfinite results.
     * This also catches an overflowing initial value before later intervals can cancel it.
     * @param accumulated integral over preceding intervals
     * @param contribution current interval integral, in the same units
     * @return finite sum
     * @throws IllegalArgumentException if the sum is not finite
     */
    private static double addIntegralContribution(double accumulated, double contribution) {
        double result = accumulated + contribution;
        if (!Double.isFinite(result)) throw new IllegalArgumentException("Integrated value exceeds finite precision");
        return result;
    }

}
