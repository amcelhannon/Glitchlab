package org.glitchlab.api.stack;

import java.util.Objects;
import org.glitchlab.api.EffectContext;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.generation.ParameterTrajectory;
import org.glitchlab.api.generation.ActivationCurve;
import org.glitchlab.api.generation.SamplingOptions;

/**
 * Immutable configuration of one occurrence of an effect. The trajectory carries
 * its typed parameter policy; no separate effect identifier or application layout is stored.
 * @param <P> effect parameter type
 * @param seed deterministic renderer seed
 * @param rendererTimeOffsetSeconds initial renderer-local time in seconds, independent of trajectory time
 * @param trajectory typed active parameter values over event-local time
 * @param region normalized image region
 * @param startTimeSeconds output time at which the effect-local clock starts
 * @param activation native strength over effect-local time
 */
public record EffectStackEntry<P>(long seed, double rendererTimeOffsetSeconds,
                                  ParameterTrajectory<P> trajectory, EffectRegion region,
                                  double startTimeSeconds, ActivationCurve activation) {
    /**
     * Creates one configured effect, validating references and clocks without
     * evaluating parameters or rendering an image.
     * @param seed deterministic seed used by the renderer
     * @param rendererTimeOffsetSeconds finite, nonnegative initial renderer-local time in seconds
     * @param trajectory typed parameter values over effect-local time
     * @param region normalized image region in which the effect is applied
     * @param startTimeSeconds finite, nonnegative output time at which the effect-local clock begins
     * @param activation native activation strength over effect-local time
     * @throws NullPointerException if trajectory, region or activation is null
     * @throws IllegalArgumentException if clocks are negative or nonfinite, or activation is unsupported by the policy
     */
    public EffectStackEntry {
        Objects.requireNonNull(trajectory, "trajectory");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(activation, "activation");
        trajectory.parameterPolicy().validateActivationCurve(activation);
        if (!Double.isFinite(startTimeSeconds) || startTimeSeconds < 0) {
            throw new IllegalArgumentException("Effect start time must be finite and nonnegative");
        }
        new EffectContext(seed, rendererTimeOffsetSeconds);
    }

    /**
     * Creates a configuration that is fully active from output time zero, with
     * no activation fades. The renderer offset does not shift the parameter trajectory.
     * @param seed deterministic seed used by the renderer
     * @param rendererTimeOffsetSeconds finite, nonnegative initial renderer-local time in seconds
     * @param trajectory typed parameter values over effect-local time
     * @param region normalized image region in which the effect is applied
     * @throws NullPointerException if trajectory or region is null
     * @throws IllegalArgumentException if the renderer time offset is negative or nonfinite
     */
    public EffectStackEntry(long seed, double rendererTimeOffsetSeconds,
                            ParameterTrajectory<P> trajectory, EffectRegion region) {
        this(seed, rendererTimeOffsetSeconds, trajectory, region, 0, ActivationCurve.FULL_ACTIVATION);
    }

    /**
     * Regenerates the trajectory's parameter targets without changing its timing,
     * interpolation modes, renderer seed, offset, region, start time or activation.
     * The sampling seed controls only parameter generation, not renderer randomness.
     * @param samplingSeed parameter-generation seed
     * @param options parameter sampling options
     * @return new occurrence with regenerated parameters and unchanged scheduling
     * @throws IllegalArgumentException if automatic generation is unsupported
     * @throws NullPointerException if options is null
     */
    public EffectStackEntry<P> regenerateParameters(long samplingSeed, SamplingOptions options) {
        var generatedTrajectory = trajectory.parameterPolicy()
                .regenerateParameterTrajectory(trajectory, samplingSeed, options);
        return new EffectStackEntry<>(seed, rendererTimeOffsetSeconds, generatedTrajectory,
                region, startTimeSeconds, activation);
    }

}
