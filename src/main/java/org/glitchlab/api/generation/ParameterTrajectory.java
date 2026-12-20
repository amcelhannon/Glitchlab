package org.glitchlab.api.generation;

import java.util.List;
import java.util.Objects;
import java.util.OptionalDouble;
import org.glitchlab.internal.KeyframeMath;

/**
 * Immutable sequence of typed active effect parameters at event-local keyframe times.
 * Each keyframe selects the interpolation toward the next keyframe; the effect parameter policy determines
 * how individual continuous, discrete and structural parameters transition.
 * Evaluation is independent of frame rate and renderer phase. A separate
 * ActivationCurve may reduce the native strength after evaluation.
 * @param <P> the effect's parameter record type
 */
public final class ParameterTrajectory<P> {
    /** Policy governing interpolation, activation and preparation compatibility. */
    private final EffectParameterPolicy<P> parameterPolicy;
    /** Immutable ordered active parameter targets. */
    private final List<Keyframe<P>> keyframes;
    /** Whether frequency differs between any two configured targets. */
    private final boolean variableFrequency;

    /**
     * Creates a validated, immutable trajectory for an effect parameter policy.
     * See the developer guide, "Generation and temporal mathematics — ParameterTrajectory".
     * @param parameterPolicy temporal policy that validates and transitions the parameter records
     * @param keyframes nonempty list of active targets in strictly increasing time order
     * @throws IllegalArgumentException if keyframes are empty, unordered or change preparation settings
     * @throws NullPointerException if an argument or keyframe is null
     */
    ParameterTrajectory(EffectParameterPolicy<P> parameterPolicy, List<Keyframe<P>> keyframes) {
        this.parameterPolicy = Objects.requireNonNull(parameterPolicy);
        this.keyframes = List.copyOf(keyframes);
        KeyframeMath.validateOrderedTimes(this.keyframes);
        // A prepared renderer is bound once. Even a HOLD jump must not change its fixed inputs.
        var definition = parameterPolicy.getDefinition();
        if (definition.requiresPreparation()) {
            P initial = this.keyframes.getFirst().value();
            for (var keyframe : this.keyframes) {
                definition.validatePreparationParameters(initial, keyframe.value());
            }
        }
        // Frequency is distinct from strength: it controls how fast motion or random
        // control positions advance. Detect variation once, not for every rendered frame.
        var frequency = parameterPolicy.getTemporalFrequencyExtractor();
        if (frequency == null) {
            variableFrequency = false;
        } else {
            // These policies interpolate frequency continuously or HOLD it. Equal
            // frequencies at every keyframe therefore imply a constant rate.
            double initial = frequency.applyAsDouble(this.keyframes.getFirst().value());
            variableFrequency = this.keyframes.stream().anyMatch(key -> frequency.applyAsDouble(key.value()) != initial);
        }
    }

    /** Identifies the temporal policy used to evaluate this trajectory.
     * @return associated typed parameter policy
     */
    public EffectParameterPolicy<P> parameterPolicy() { return parameterPolicy; }

    /**
     * See the developer guide, "Generation and temporal mathematics — ParameterTrajectory".
     * @return immutable ordered active targets
     */
    public List<Keyframe<P>> keyframes() { return keyframes; }


    /**
     * Returns the active effect parameters at the requested event-local time. Finite times
     * outside the interval retain the nearest endpoint's parameters.
     * See the developer guide, "Generation and temporal mathematics — ParameterTrajectory".
     * @param seconds event-local time in seconds, including times outside the trajectory
     * @return active parameter record; exact targets are returned at keyframe times
     * @throws IllegalArgumentException if time is not finite
     */
    public P evaluateParametersAtTime(double seconds) {
        return KeyframeMath.evaluateValueAt(keyframes, seconds, parameterPolicy::interpolateParameters);
    }
    /**
     * Calculates accumulated cycles for a variable-frequency trajectory, independent of
     * rendering order. The renderer offset represents travel before local time zero
     * at the first keyframe's frequency. Integration then follows the trajectory
     * from time zero, including periods of zero activation. Constant frequencies
     * retain the renderer's original multiplication; independent preview sweeps
     * do not call this method.
     * See the developer guide, "Temporal curve utilities — Integrated frequency".
     * @param seconds finite nonnegative event-local elapsed seconds
     * @param rendererTimeOffsetSeconds finite nonnegative initial renderer offset in seconds
     * @return integrated cycles, or empty for constant frequency or no configurable frequency
     * @throws IllegalArgumentException if either time is invalid or integration overflows
     */
    public OptionalDouble calculateAccumulatedCyclesAtTime(double seconds, double rendererTimeOffsetSeconds) {
        KeyframeMath.validateKeyframeTime(seconds);
        KeyframeMath.validateKeyframeTime(rendererTimeOffsetSeconds);
        if (!variableFrequency) return OptionalDouble.empty();
        var frequency = parameterPolicy.getTemporalFrequencyExtractor();
        // Start the integral with the offset contribution to preserve the original
        // addition order and nonfinite-intermediate safeguards.
        double initialCycles = frequency.applyAsDouble(keyframes.getFirst().value()) * rendererTimeOffsetSeconds;
        return OptionalDouble.of(KeyframeMath.integrateKeyframeValues(
                keyframes, frequency, seconds, initialCycles));
    }

    /** Compares the immutable policy and resolved keyframes (including interpolation modes), not object identity. */
    @Override
    public boolean equals(Object other) {
        return other instanceof ParameterTrajectory<?> trajectory
                && parameterPolicy == trajectory.parameterPolicy
                && keyframes.equals(trajectory.keyframes);
    }

    /** Returns a hash consistent with the trajectory's value equality. */
    @Override
    public int hashCode() {
        return Objects.hash(parameterPolicy, keyframes);
    }
    /** Provides readable diagnostic information for the current stack editor. */
    @Override
    public String toString() {
        return "ParameterTrajectory[effect=" + parameterPolicy.getName()
                + ", keyframes=" + keyframes + "]";
    }
}
