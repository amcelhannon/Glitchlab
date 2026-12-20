package org.glitchlab.api.stack;

import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import org.glitchlab.api.EffectContext;
import org.glitchlab.api.EffectStep;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.api.generation.EffectParameterPolicy;
import org.glitchlab.internal.InterpolationMath;
import org.glitchlab.internal.ParameterValidation;

/** Constructs executable steps from typed configurations without rendering images. */
public final class EffectStepFactory {
    /** Utility class; not instantiated. */
    private EffectStepFactory() { }

    /**
     * Constructs active ordinary steps in stack order without rendering images.
     * @param stack configured effects
     * @param outputTimeSeconds finite nonnegative output time in seconds
     * @return immutable list of active steps
     * @throws IllegalArgumentException if the time or resulting configuration is invalid
     * @throws IllegalStateException if an entry requires a prepared renderer
     */
    public static List<EffectStep<?>> createEffectStepsAtTime(EffectStack stack, double outputTimeSeconds) {
        validateOutputTime(outputTimeSeconds);
        return stack.entries().stream().<EffectStep<?>>flatMap(entry ->
                createEffectStepAtTime(entry, outputTimeSeconds).stream()).toList();
    }

    /**
     * Constructs one ordinary step using the effect-local time to evaluate its parameters.
     * @param <P> effect parameter type
     * @param entry configured effect
     * @param outputTimeSeconds finite nonnegative output time in seconds
     * @return executable step, or empty before the start or at zero activation
     * @throws IllegalArgumentException if time or the resulting configuration is invalid
     * @throws IllegalStateException if the entry requires a prepared renderer
     */
    public static <P> Optional<EffectStep<P>> createEffectStepAtTime(EffectStackEntry<P> entry, double outputTimeSeconds) {
        validateOutputTime(outputTimeSeconds);
        return createActiveEffectStep(entry, entry.trajectory().parameterPolicy().getDefinition().getOrdinaryRenderer(),
                outputTimeSeconds, outputTimeSeconds - entry.startTimeSeconds(), false);
    }

    /**
     * Constructs active ordinary preview steps with independent parameter selection and renderer time.
     * @param stack configured effects
     * @param outputTimeSeconds finite nonnegative output time in seconds
     * @param progress normalized position along each trajectory, in [0, 1]
     * @return immutable list of active preview steps in stack order
     * @throws IllegalArgumentException if time, progress or configuration is invalid
     * @throws IllegalStateException if the configuration requires a prepared renderer
     */
    public static List<EffectStep<?>> createPreviewEffectSteps(EffectStack stack, double outputTimeSeconds, double progress) {
        validateOutputTime(outputTimeSeconds);
        ParameterValidation.validateNormalizedValue(progress, "Sweep progress");
        return stack.entries().stream().<EffectStep<?>>flatMap(entry ->
                createPreviewEffectStep(entry, outputTimeSeconds, progress).stream()).toList();
    }

    /**
     * Maps normalized preview progress of an ordinary effect onto the trajectory's first-to-last time interval.
     * Activation and renderer elapsed time use the effect-local clock, independent of sweep progress.
     * Before the configured start or at zero activation, returns an empty optional.
     * See the developer guide, "Generation and temporal mathematics — ParameterTrajectory".
     * @param <P> effect parameter type
     * @param entry configured effect
     * @param outputTimeSeconds finite nonnegative output time in seconds
     * @param progress normalized position along the trajectory, in [0, 1]
     * @return executable preview step, or empty when inactive
     * @throws IllegalArgumentException if time, progress or configuration is invalid
     * @throws IllegalStateException if the configuration requires a prepared renderer
     */
    public static <P> Optional<EffectStep<P>> createPreviewEffectStep(EffectStackEntry<P> entry, double outputTimeSeconds, double progress) {
        validateOutputTime(outputTimeSeconds);
        ParameterValidation.validateNormalizedValue(progress, "Sweep progress");
        var frames = entry.trajectory().keyframes();
        double start = frames.getFirst().seconds();
        double end = frames.getLast().seconds();
        double trajectoryTime = progress == 0 ? start : progress == 1 ? end
                : InterpolationMath.interpolateLinearlyWithinEndpoints(start, end, progress);
        return createActiveEffectStep(entry, entry.trajectory().parameterPolicy().getDefinition().getOrdinaryRenderer(),
                outputTimeSeconds, trajectoryTime, true);
    }

    /**
     * Constructs active steps from a prepared stack without binding or preparing any renderer.
     * The supplied order is the execution order; an inactive occurrence contributes no step.
     * The preparation coordinator must supply correctly associated entries and renderers.
     * This factory never binds again or chooses a different renderer for a bound entry.
     * Ordinary and prepared renderers use the same temporal evaluation and native activation.
     * See the developer guide, "Configuration and execution — Prepared renderer binding".
     * @param boundEffects runtime associations in stack order
     * @param outputTimeSeconds finite nonnegative output time in seconds
     * @return immutable ordered list of executable steps
     * @throws IllegalArgumentException if time or the resulting configuration is invalid
     * @throws NullPointerException if the list or any association is null
     */
    public static List<EffectStep<?>> createBoundEffectStepsAtTime(List<BoundEffect<?>> boundEffects,
            double outputTimeSeconds) {
        validateOutputTime(outputTimeSeconds);
        return boundEffects.stream().<EffectStep<?>>flatMap(bound ->
                createBoundEffectStepAtTime(bound, outputTimeSeconds).stream()).toList();
    }

    /**
     * Preserves the association's generic parameter type while constructing a scheduled step.
     * @param <P> effect parameter type
     * @param boundEffect configured occurrence and its existing renderer
     * @param outputTimeSeconds validated output time in seconds
     * @return executable step, or empty when the occurrence is inactive
     * @throws IllegalArgumentException if the resulting configuration is invalid
     */
    private static <P> Optional<EffectStep<P>> createBoundEffectStepAtTime(BoundEffect<P> boundEffect,
            double outputTimeSeconds) {
        var entry = boundEffect.configuration();
        return createActiveEffectStep(entry, boundEffect.renderer(), outputTimeSeconds,
                outputTimeSeconds - entry.startTimeSeconds(), false);
    }

    /**
     * Validates output time even when the stack is empty.
     * @param outputTimeSeconds output time in seconds
     * @throws IllegalArgumentException if time is negative or nonfinite
     */
    private static void validateOutputTime(double outputTimeSeconds) {
        if (!Double.isFinite(outputTimeSeconds) || outputTimeSeconds < 0) {
            throw new IllegalArgumentException("Output time must be finite and nonnegative");
        }
    }

    /**
     * Evaluates timing, activation and parameter values before constructing one active step.
     * The parameter trajectory is evaluated independently of renderer elapsed time.
     * Normal playback integrates frequency on the event-local clock, including
     * inactive gaps; independent previews hold the chosen frequency at the supplied
     * renderer time. Native activation is applied after parameter evaluation.
     * See the developer guide, "Generation and temporal mathematics — EffectStepFactory".
     * @param <P> effect parameter type
     * @param entry configured typed effect occurrence
     * @param renderer renderer already selected or bound for this occurrence
     * @param outputTimeSeconds nonnegative output time in seconds
     * @param trajectoryTime seconds at which to evaluate the parameter trajectory
     * @param independentPreview whether the selected frequency is held constant over renderer time
     * @return active executable step, or empty when inactive
     * @throws IllegalArgumentException if the resulting context or parameters are invalid
     */
    private static <P> Optional<EffectStep<P>> createActiveEffectStep(EffectStackEntry<P> entry, FrameEffect<P> renderer,
            double outputTimeSeconds, double trajectoryTime, boolean independentPreview) {
        double localTime = outputTimeSeconds - entry.startTimeSeconds();
        if (localTime < 0) return Optional.empty();
        double activationStrength = entry.activation().evaluateActivationStrengthAtTime(localTime);
        if (activationStrength == 0) return Optional.empty();
        var trajectory = entry.trajectory();
        // Preview sweeps select parameters independently of the renderer clock; only
        // actual playback integrates the history of the configured frequency.
        var cycles = independentPreview ? OptionalDouble.empty()
                : trajectory.calculateAccumulatedCyclesAtTime(localTime, entry.rendererTimeOffsetSeconds());
        var context = new EffectContext(entry.seed(), entry.rendererTimeOffsetSeconds() + localTime, cycles);
        return Optional.of(createEffectStepWithRenderer(renderer, trajectory.parameterPolicy(),
                trajectory.evaluateParametersAtTime(trajectoryTime),
                activationStrength, context, entry.region()));
    }

    /**
     * Constructs an executable step from already evaluated parameters and a specified
     * activation strength. The policy adjusts the parameters for native activation
     * and the definition supplies the ordinary renderer; context and region are retained unchanged.
     * This method does not evaluate a trajectory or schedule an effect. Even zero
     * strength produces a step; scheduled callers skip inactive entries before calling it.
     * See the developer guide, "Generation and temporal mathematics — EffectStepFactory".
     * @param parameterPolicy typed parameter policy and effect definition
     * @param parameters evaluated parameters before activation adjustment
     * @param activationStrength normalized native activation
     * @param context renderer seed, elapsed time and optional integrated cycle position
     * @param region normalized image region
     * @param <P> effect parameter type
     * @return executable step, without rendering
     * @throws IllegalArgumentException if activation strength or the resulting parameters are invalid
     * @throws IllegalStateException if the definition requires a prepared renderer
     */
    public static <P> EffectStep<P> createEffectStepFromExplicitParameters(
            EffectParameterPolicy<P> parameterPolicy, P parameters, double activationStrength,
            EffectContext context, EffectRegion region) {
        return createEffectStepWithRenderer(parameterPolicy.getDefinition().getOrdinaryRenderer(), parameterPolicy,
                parameters, activationStrength, context, region);
    }

    /**
     * Applies native activation and constructs a step using the supplied renderer.
     * Neither parameter evaluation nor binding is performed here; both ordinary and
     * prepared execution reach this same operation.
     * @param <P> effect parameter type
     * @param renderer already selected or bound renderer
     * @param parameterPolicy authoritative native activation rules
     * @param parameters evaluated parameters before activation adjustment
     * @param activationStrength normalized native activation
     * @param context renderer seed, elapsed time and optional integrated cycles
     * @param region normalized image region
     * @return executable effect step
     * @throws IllegalArgumentException if activation or resulting parameters are invalid
     */
    private static <P> EffectStep<P> createEffectStepWithRenderer(FrameEffect<P> renderer,
            EffectParameterPolicy<P> parameterPolicy, P parameters, double activationStrength,
            EffectContext context, EffectRegion region) {
        return new EffectStep<>(renderer,
                parameterPolicy.calculateActivatedParameters(parameters, activationStrength),
                context, region);
    }
}
