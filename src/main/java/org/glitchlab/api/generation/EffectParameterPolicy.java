package org.glitchlab.api.generation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.ToDoubleFunction;

import org.glitchlab.internal.ParameterValidation;
import org.glitchlab.internal.KeyframeMath.ValueTransition;

/**
 * Typed temporal policy for an effect definition; delegates automatic draws to the catalog.
 * Manually configured definitions may support explicit trajectories without supporting
 * preferred or automatic parameter generation.
 * @param <P> effect-specific parameter record type
 */
public final class EffectParameterPolicy<P> {
    /** Native activation adjustment for a particular effect parameter type.
     * @param <P> effect-specific parameter record type
     */
    @FunctionalInterface
    interface Activation<P> {
        /**
         * Adjusts effect intensity without changing unrelated structural settings.
         * @param active technically valid unactivated settings
         * @param strength normalized activation in [0, 1]
         * @return technically valid settings scaled by native activation
         */
        P apply(P active, double strength);
    }

    /** Authoritative configuration and renderer binding. */
    private final EffectDefinition<P> definition;
    /** Checks automatically selected settings against artistic constraints. */
    private final Predicate<P> artisticValidity;
    /** Combines automatic targets without changing fixed structural parameters. */
    private final BiFunction<P, P, P> fixedStructure;
    /** Evaluates intermediate parameter values from explicit endpoints. */
    private final ValueTransition<P> transition;
    /** Native intensity adjustment; absent for binary-only effects. */
    private final Activation<P> activation;
    /** Optional motion-rate extractor for accumulated cycle integration. */
    private final ToDoubleFunction<P> temporalFrequency;

    /**
     * Defines how one effect generates animated settings, transitions between them,
     * and changes its native strength when activation varies.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicy".
     * @param definition catalog-owned renderer and sampling rules
     * @param artisticValidity artistic validity predicate for automatically sampled targets;
     *                         always false for manual-only definitions
     * @param fixedStructure combines the first draw's structure with a later strength target;
     *                       unused when the definition does not support automatic draws
     * @param transition interpolates explicit active endpoints
     * @param activation maps active parameters to technically valid native intensity,
     *                   or null when the effect only supports binary activation
     * @param temporalFrequency frequency extractor in cycles or random control intervals per second,
     *                          or null when no configurable rate exists; used for detecting
     *                          changing frequency and integrating accumulated motion, not activation
     */
    EffectParameterPolicy(EffectDefinition<P> definition,
            Predicate<P> artisticValidity, BiFunction<P, P, P> fixedStructure,
            ValueTransition<P> transition, Activation<P> activation,
            ToDoubleFunction<P> temporalFrequency) {
        this.definition = Objects.requireNonNull(definition);
        this.artisticValidity = artisticValidity;
        this.fixedStructure = fixedStructure;
        this.transition = transition;
        this.activation = activation;
        this.temporalFrequency = temporalFrequency;
    }

    /**
     * Returns the typed function that reads the renderer's frequency from a parameter record.
     * This measures a rate of motion rather than effect
     * intensity. The three current frequency policies use scalar interpolation or HOLD,
     * and their activation adjustments leave frequency unchanged.
     * @return frequency extractor in cycles per second, or null for non-frequency policies
     */
    ToDoubleFunction<P> getTemporalFrequencyExtractor() { return temporalFrequency; }

    /** Returns the authoritative definition for this temporal policy.
     * @return catalog definition associated with this policy
     */
    public EffectDefinition<P> getDefinition() { return definition; }

    /** Identifies the effect associated with this policy.
     * @return stable catalog name
     */
    public String getName() { return definition.getName(); }
    /**
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicy".
     * @param parameters candidate settings, possibly null
     * @return whether non-null parameters satisfy artistic sampling bounds; false for manual-only policies
     */
    public boolean isWithinArtisticRanges(P parameters) { return parameters != null && artisticValidity.test(parameters); }

    /**
     * Rejects null or out-of-range automatically generated settings.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicy".
     * @param parameters candidate automatic settings
     * @throws IllegalArgumentException if null or outside artistic sampling bounds
     */
    void validateArtisticConfiguration(P parameters) {
        if (!isWithinArtisticRanges(parameters)) throw new IllegalArgumentException(getName() + ": outside artistic sampling ranges");
    }

    /** Samples settings with the catalog default sampling options.
     * @param seed parameter-generation seed
     * @return a seeded automatic draw using the default sampling options
     */
    public P sampleParameters(long seed) { return sampleParameters(seed, SamplingOptions.defaults()); }
    /** Samples settings using the selected sampling policy.
     * @param seed parameter-generation seed
     * @param policy selection policy for parameter values
     * @return a seeded automatic draw using the selected policy
     */
    public P sampleParameters(long seed, SamplingPolicy policy) { return sampleParameters(seed, new SamplingOptions(policy)); }
    /**
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicy".
     * @param seed parameter-generation seed
     * @param options sampling policy and categorical preference probability
     * @return a seeded automatic draw verified against the active artistic bounds
     * @throws IllegalArgumentException if automatic generation is unsupported or settings violate artistic bounds
     * @throws NullPointerException if options is null
     */
    public P sampleParameters(long seed, SamplingOptions options) {
        P result = definition.sampleParameters(new ParameterSampler(seed, Objects.requireNonNull(options)));
        validateArtisticConfiguration(result);
        return result;
    }

    /**
     * Creates an automatic fixed-structure trajectory using the supplied policy and times in seconds.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicy".
     * @param seed parameter-generation seed
     * @param policy sampling policy for the targets
     * @param times strictly increasing nonnegative local keyframe times in seconds
     * @param interpolation mode used between consecutive targets
     * @return immutable validated trajectory
     * @throws IllegalArgumentException if times or sampled targets are invalid
     */
    public ParameterTrajectory<P> createParameterTrajectory(long seed, SamplingPolicy policy, List<Double> times,
            InterpolationMode interpolation) {
        return createParameterTrajectory(seed, new SamplingOptions(policy), times, interpolation);
    }

    /**
     * Creates an automatic fixed-structure trajectory with default sampling and smooth interpolation.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicy".
     * @param seed parameter-generation seed
     * @param times strictly increasing nonnegative local keyframe times in seconds
     * @return immutable validated trajectory
     * @throws IllegalArgumentException if times or sampled targets are invalid
     */
    public ParameterTrajectory<P> createParameterTrajectory(long seed, List<Double> times) {
        return createParameterTrajectory(seed, SamplingOptions.defaults(), times, InterpolationMode.SMOOTH);
    }

    /** Creates a constant typed trajectory without requiring caller-supplied keyframes.
     * @param parameters technically valid constant settings
     * @return trajectory with one HOLD keyframe at time zero
     * @throws NullPointerException if parameters is null
     */
    public ParameterTrajectory<P> createConstantTrajectory(P parameters) {
        return createParameterTrajectory(List.of(new Keyframe<>(0, parameters, InterpolationMode.HOLD)));
    }

    /** First draw fixes structure. Each later draw supplies only native strength targets.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicy".
     * @param seed parameter-generation seed, independent of renderer seeds
     * @param options sampling policy and categorical preference probability
     * @param times increasing event-local keyframe times in seconds
     * @param interpolation interpolation between active keyframes
     * @return immutable validated trajectory
     */
    public ParameterTrajectory<P> createParameterTrajectory(long seed, SamplingOptions options, List<Double> times,
            InterpolationMode interpolation) {
        return generateParameterTrajectory(seed, options, List.copyOf(times), index -> interpolation);
    }

    /**
     * Regenerates all parameter targets together using the same fixed-structure sampling
     * rules as initial generation. The first new draw determines the new structure;
     * the previous trajectory supplies only keyframe times and interval interpolation modes.
     * No previous parameter value or renderer seed participates in the new draws.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicy".
     * @param previous existing trajectory belonging to this policy
     * @param seed parameter-generation seed, independent of the renderer seed
     * @param options sampling policy and categorical preference probability
     * @return new validated trajectory retaining the original timing and interpolation modes
     * @throws IllegalArgumentException if the trajectory belongs to another policy or automatic generation is unsupported
     * @throws NullPointerException if previous or options is null
     */
    public ParameterTrajectory<P> regenerateParameterTrajectory(ParameterTrajectory<P> previous,
            long seed, SamplingOptions options) {
        Objects.requireNonNull(previous, "previous trajectory");
        if (previous.parameterPolicy() != this) {
            throw new IllegalArgumentException("Trajectory belongs to another effect policy");
        }
        var previousKeyframes = previous.keyframes();
        var times = previousKeyframes.stream().map(Keyframe::seconds).toList();
        return generateParameterTrajectory(seed, options, times,
                index -> previousKeyframes.get(index).transitionModeToNext());
    }

    /**
     * Generates targets in keyframe order with one sequential sampling stream. The first
     * draw fixes structural settings; subsequent draws provide new strength targets.
     * The supplied mode lookup lets initial generation and regeneration use this same
     * loop without constructing a temporary trajectory or drawing parameters twice.
     * @param seed parameter-generation seed
     * @param options sampling options
     * @param times immutable list of requested keyframe times
     * @param interpolationAtIndex supplies the interval mode for each keyframe index
     * @return validated trajectory containing the final resolved targets
     */
    private ParameterTrajectory<P> generateParameterTrajectory(long seed, SamplingOptions options,
            List<Double> times, IntFunction<InterpolationMode> interpolationAtIndex) {
        var stream = new ParameterSampler(seed, Objects.requireNonNull(options));
        var keyframes = new ArrayList<Keyframe<P>>();
        P firstDraw = null;
        for (int index = 0; index < times.size(); index++) {
            P draw = definition.sampleParameters(stream);
            if (firstDraw == null) firstDraw = draw;
            P target = fixedStructure.apply(firstDraw, draw);
            validateArtisticConfiguration(target);
            keyframes.add(new Keyframe<>(times.get(index), target, interpolationAtIndex.apply(index)));
        }
        return createParameterTrajectory(keyframes);
    }

    /** Explicit transitions use technical parameter contracts, not artistic sampling limits.
     * Explicit frequency changes are integrated by the stack execution architecture.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicy".
     * @param keyframes active settings with strictly increasing event-local times in seconds,
     *                  each specifying its interpolation mode toward the next keyframe
     * @return immutable trajectory; keyframes use the effect parameter record’s technical limits
     */
    public ParameterTrajectory<P> createParameterTrajectory(List<Keyframe<P>> keyframes) {
        return new ParameterTrajectory<>(this, keyframes);
    }

    /**
     * Interpolates technically valid endpoints at normalized progress; preserves exact endpoints.
     * Intermediate records are validated by their constructors.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicy".
     * @param from starting technically valid settings
     * @param to ending technically valid settings
     * @param progress eased interpolation fraction in [0, 1]
     * @return exact endpoint or interpolated settings
     * @throws IllegalArgumentException if an intermediate record violates technical constraints
     */
    P interpolateParameters(P from, P to, double progress) {
        if (progress == 0) return from;
        if (progress == 1) return to;
        return transition.apply(from, to, progress);
    }

    /**
     * Validates the whole activation envelope before preparation or rendering.
     * Ordinary native-activation policies accept any valid normalized curve. A binary-only
     * policy accepts zero/one endpoints and permits a change only through a HOLD interval.
     * @param curve configured event-local activation envelope
     * @throws IllegalArgumentException if the curve uses unsupported partial activation
     * @throws NullPointerException if the curve is null
     */
    public void validateActivationCurve(ActivationCurve curve) {
        Objects.requireNonNull(curve, "curve");
        if (activation != null) return;
        var frames = curve.keyframes();
        for (int index = 0; index < frames.size(); index++) {
            var frame = frames.get(index);
            if (frame.value() != 0.0 && frame.value() != 1.0) {
                throw new IllegalArgumentException(getName() + " requires binary activation");
            }
            if (index + 1 < frames.size() && frame.value().doubleValue() != frames.get(index + 1).value()
                    && frame.transitionModeToNext() != InterpolationMode.HOLD) {
                throw new IllegalArgumentException(getName() + " requires HOLD transitions between different activation values");
            }
        }
    }

    /** Computes native technical parameters, potentially outside artistic sampling ranges at low activation.
     * See the developer guide, "Generation and temporal mathematics — EffectParameterPolicy".
     * @param active technically valid settings
     * @param strength normalized activation in [0, 1]
     * @return native settings, with exact original settings at strength 1
     * @throws IllegalArgumentException if activation is invalid or a binary-only effect
     *                                  is asked to construct parameters below full activation
     */
    public P calculateActivatedParameters(P active, double strength) {
        Objects.requireNonNull(active, "active parameters");
        if (!ParameterValidation.isNormalizedValue(strength)) {
            throw new IllegalArgumentException("Activation must be in [0,1]");
        }
        if (strength == 1) return active;
        if (activation == null) {
            throw new IllegalArgumentException(getName() + " supports binary activation; bypass inactive effects");
        }
        return activation.apply(active, strength);
    }

}
