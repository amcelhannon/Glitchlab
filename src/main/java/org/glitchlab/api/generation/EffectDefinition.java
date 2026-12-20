package org.glitchlab.api.generation;

import java.awt.Dimension;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.api.generation.ParameterChoices.Key;

/**
 * Authoritative effect identity, parameter-resolution rules and renderer binding.
 * Ordinary definitions reuse a stateless renderer. Preparation-dependent definitions
 * bind a separate renderer to each configured occurrence without storing its resources here.
 * A prepared renderer belongs to the prepared recipe for as long as that recipe is reused;
 * this shared definition is not mutated when another occurrence is bound.
 * Some definitions require explicitly supplied parameters: preferred or automatic
 * generation is not necessarily supported by every catalog entry.
 * @param <P> immutable effect parameter type
 */
public final class EffectDefinition<P> {
    /** Stable catalog identifier. */
    private final String name;
    /** Concrete immutable parameter record, selected by the catalog rather than external input. */
    private final Class<P> parameterType;
    /** Shared renderer for ordinary effects, absent for preparation-dependent effects. */
    private final FrameEffect<P> ordinaryRenderer;
    /** Constructs a renderer for a specific occurrence; absent for ordinary effects. */
    private final BiFunction<P, PreparationInputs, FrameEffect<P>> preparedRendererBinding;
    /** Resolves reference identifiers, times and retained payload before binding. */
    private final BiFunction<P, Dimension, PreparationRequest> preparationRequest;
    /** Tests whether two parameter records require the same preparation. */
    private final BiPredicate<P, P> preparationCompatibility;
    /** Authoritative parameter construction rules. */
    private final Function<ParameterResolver, P> parameterFactory;
    /** Immutable parameter keys in dependency order. */
    private final List<Key<?>> parameterKeys;

    /**
     * Creates a catalog entry pairing a renderer with the rules for its own parameter type.
     * See the developer guide, "Generation and temporal mathematics — EffectDefinition".
     * @param name stable catalog name
     * @param parameterType concrete parameter type for this definition
     * @param ordinaryRenderer stateless renderer
     * @param parameterFactory rules that construct validated parameters
     * @param parameterKeys typed keys in resolution order, for API and CLI discovery
     * @throws NullPointerException if an argument or key is null
     */
    EffectDefinition(String name, Class<P> parameterType, FrameEffect<P> ordinaryRenderer,
                     Function<ParameterResolver, P> parameterFactory, List<Key<?>> parameterKeys) {
        this(name, parameterType, Objects.requireNonNull(ordinaryRenderer, "ordinaryRenderer"),
                null, null, null, parameterFactory, parameterKeys);
    }

    /**
     * Creates a definition whose renderer requires per-occurrence reference preparation.
     * The function receives resolved inputs, never a stack or pipeline; it must not
     * retain caller-owned mutable images. The definition retains no prepared renderer.
     * A renderer must support repeated, arbitrary-time calls; concurrent use is safe only
     * if retained resources are immutable and rendering workspaces are independent.
     * @param <P> immutable effect parameter type
     * @param name stable catalog identifier
     * @param parameterType concrete parameter type for this definition
     * @param binding function that creates a renderer from initial settings and resolved references
     * @param request describes required references and retained payload for source dimensions;
     *                must be deterministic and must not mutate the supplied dimension value
     * @param preparationCompatibility compares only settings that determine retained preparation
     * @param parameterFactory rules for constructing validated parameters
     * @param parameterKeys typed keys in resolution order
     * @return immutable preparation-dependent definition
     * @throws NullPointerException if any argument or key is null
     */
    static <P> EffectDefinition<P> createPreparationDependentDefinition(String name, Class<P> parameterType,
            BiFunction<P, PreparationInputs, FrameEffect<P>> binding,
            BiFunction<P, Dimension, PreparationRequest> request,
            BiPredicate<P, P> preparationCompatibility,
            Function<ParameterResolver, P> parameterFactory, List<Key<?>> parameterKeys) {
        return new EffectDefinition<>(name, parameterType, null, Objects.requireNonNull(binding, "binding"),
                Objects.requireNonNull(request, "request"),
                Objects.requireNonNull(preparationCompatibility, "preparationCompatibility"),
                parameterFactory, parameterKeys);
    }

    /**
     * Stores one of the two renderer sources and the shared configuration rules.
     * Only the ordinary constructor and the named preparation-dependent factory call this method.
     * @param name stable catalog identifier
     * @param parameterType concrete parameter type for this definition
     * @param ordinaryRenderer shared ordinary renderer, or null for a preparation-dependent definition
     * @param preparedRendererBinding preparation function, or null for an ordinary definition
     * @param preparationRequest reference and payload description, or null for an ordinary definition
     * @param preparationCompatibility fixed-preparation comparison, or null for an ordinary definition
     * @param parameterFactory rules for constructing validated parameters
     * @param parameterKeys typed keys in resolution order
     * @throws NullPointerException if the name, parameter rules or keys are null
     */
    private EffectDefinition(String name, Class<P> parameterType, FrameEffect<P> ordinaryRenderer,
            BiFunction<P, PreparationInputs, FrameEffect<P>> preparedRendererBinding,
            BiFunction<P, Dimension, PreparationRequest> preparationRequest,
            BiPredicate<P, P> preparationCompatibility,
            Function<ParameterResolver, P> parameterFactory, List<Key<?>> parameterKeys) {
        this.name = Objects.requireNonNull(name);
        this.parameterType = Objects.requireNonNull(parameterType, "parameterType");
        this.ordinaryRenderer = ordinaryRenderer;
        this.preparedRendererBinding = preparedRendererBinding;
        this.preparationRequest = preparationRequest;
        this.preparationCompatibility = preparationCompatibility;
        this.parameterFactory = Objects.requireNonNull(parameterFactory);
        this.parameterKeys = List.copyOf(parameterKeys);
    }

    /**
     * Identifies definitions that need resolved reference content before execution.
     * @return true if a renderer must be bound to prepared resources
     */
    public boolean requiresPreparation() { return preparedRendererBinding != null; }

    /**
     * Describes the references and retained primitive payload without retrieving images,
     * allocating geometry or binding a renderer. The coordinator uses the same first
     * keyframe for this request and for binding. Ordinary definitions have no request.
     * @param initialParameters first keyframe parameters
     * @param sourceWidth composed source width in pixels
     * @param sourceHeight composed source height in pixels
     * @return preparation request for this occurrence
     * @throws IllegalStateException if this definition is ordinary
     * @throws IllegalArgumentException if dimensions are invalid
     * @throws NullPointerException if parameters or the request result are null
     */
    public PreparationRequest createPreparationRequest(P initialParameters, int sourceWidth, int sourceHeight) {
        if (!requiresPreparation()) throw new IllegalStateException(name + " has no preparation request");
        if (sourceWidth < 1 || sourceHeight < 1) throw new IllegalArgumentException("Invalid source dimensions");
        return Objects.requireNonNull(preparationRequest.apply(Objects.requireNonNull(initialParameters),
                new Dimension(sourceWidth, sourceHeight)), "preparation request");
    }

    /**
     * Immutable reference and resource requirements for one prepared occurrence.
     * The payload estimate must cover retained primitive arrays, not temporary
     * preparation work, image providers, Java object headers or render workspaces.
     * @param targetSource logical target identifier
     * @param targetTimeSeconds target-media time
     * @param captureTimeSeconds output time at which the preceding stack is captured
     * @param retainedPreparationBytes nonnegative estimated retained primitive payload
     */
    public record PreparationRequest(String targetSource, double targetTimeSeconds,
                                     double captureTimeSeconds, long retainedPreparationBytes) {
        /**
         * Validates the request without resolving any media.
         * @param targetSource nonblank target identifier
         * @param targetTimeSeconds finite nonnegative target-media time
         * @param captureTimeSeconds finite nonnegative output capture time
         * @param retainedPreparationBytes nonnegative estimated retained bytes
         * @throws IllegalArgumentException if an identifier, time or byte count is invalid
         * @throws NullPointerException if the target identifier is null
         */
        public PreparationRequest {
            Objects.requireNonNull(targetSource, "targetSource");
            if (targetSource.isBlank() || !Double.isFinite(targetTimeSeconds) || targetTimeSeconds < 0
                    || !Double.isFinite(captureTimeSeconds) || captureTimeSeconds < 0 || retainedPreparationBytes < 0) {
                throw new IllegalArgumentException("Invalid preparation request");
            }
        }
    }

    /**
     * Gets the existing ordinary renderer or prepares a new renderer for one configured
     * occurrence. Ordinary effects return
     * their existing shared renderer without allocating preparation resources.
     * Prepared effects construct an independent renderer once per occurrence, before frame execution.
     * The preparation coordinator owns that association and retains it throughout the prepared
     * recipe lifetime, including inactive intervals. Each invocation for a prepared effect
     * creates a new binding; render calls must reuse it rather than invoking this method
     * again. The coordinator must bind the entry's own initial parameters and resolved references;
     * matching the Java parameter type alone cannot prove that the references are correct.
     * See the developer guide, "Configuration and execution — Prepared renderer binding".
     * @param initialParameters validated first keyframe settings, before activation adjustment
     * @param inputs resolved reference content and deterministic preparation seed, distinct from parameter sampling; may be null only for ordinary effects
     * @return the shared ordinary renderer or a newly prepared occurrence-specific renderer accepting P
     * @throws NullPointerException if parameters, required inputs or binding result are null
     */
    public FrameEffect<P> getOrPrepareRenderer(P initialParameters, PreparationInputs inputs) {
        Objects.requireNonNull(initialParameters, "initialParameters");
        if (!requiresPreparation()) return ordinaryRenderer;
        return Objects.requireNonNull(preparedRendererBinding.apply(initialParameters,
                Objects.requireNonNull(inputs, "preparation inputs")), "bound renderer");
    }

    /**
     * Rejects a change to preparation-dependent settings within one trajectory.
     * Ordinary definitions impose no additional preparation constraint.
     * @param initial first keyframe parameters used when binding
     * @param candidate parameters of another keyframe, including HOLD endpoints
     * @throws IllegalArgumentException if the candidate would require a different preparation
     */
    void validatePreparationParameters(P initial, P candidate) {
        if (requiresPreparation() && !preparationCompatibility.test(initial, candidate)) {
            throw new IllegalArgumentException(name + " preparation settings must remain constant across keyframes");
        }
    }

    /** Identifies this effect in catalog and configuration lookups.
     * @return stable built-in effect name
     */
    public String getName() { return name; }

    /**
     * See the developer guide, "Generation and temporal mathematics — EffectDefinition".
     * @return the stateless renderer accepting this definition's parameter type
     * @throws IllegalStateException if the effect requires reference preparation; use getOrPrepareRenderer instead
     */
    public FrameEffect<P> getOrdinaryRenderer() {
        if (requiresPreparation()) throw new IllegalStateException(name + " requires a bound renderer");
        return ordinaryRenderer;
    }

    /**
     * Identifies the concrete parameter type without constructing example parameters.
     * The recipe codec uses this catalog-supplied type; recipe input never selects a Java class.
     * @return immutable parameter class for this definition
     */
    public Class<P> getParameterType() { return parameterType; }

    /** Provides the authoritative keys for selecting and describing parameters.
     * @return immutable list of typed parameter keys in dependency order
     */
    public List<Key<?>> getParameterKeys() { return parameterKeys; }

    /**
     * Constructs concrete, validated effect parameters of type P from the selected
     * settings, without rendering or filesystem access.
     * Preferred selections and manual values do not advance the random stream.
     * Manual-only definitions reject unresolved preferred or random selections;
     * callers must supply every required choice explicitly.
     * See the developer guide, "Generation and temporal mathematics — EffectDefinition".
     * @param choices per-parameter preferred, random or manual selections
     * @param seed seed for the parameter sampling stream, not the renderer seed
     * @param options uniform or preferred-weighted random sampling options
     * @return validated effect parameters; manual values are not clamped to artistic bounds
     * @throws IllegalArgumentException for incompatible choices or invalid parameter values
     */
    public P createResolvedParameters(ParameterChoices choices, long seed, SamplingOptions options) {
        var resolver = new ParameterResolver(choices, seed, options);
        P result = parameterFactory.apply(resolver);
        resolver.validateAllOverridesUsed();
        return result;
    }

    /**
     * Draws one complete configuration from an existing sequential trajectory sampler.
     * Uses the same catalog rules as ordinary resolution without reseeding.
     * See the developer guide, "Generation and temporal mathematics — EffectDefinition".
     * @param stream shared sampler, advanced only by its normal selection rules
     * @return validated automatic parameters
     * @throws IllegalArgumentException if the definition requires manual choices
     */
    P sampleParameters(ParameterSampler stream) {
        return parameterFactory.apply(new ParameterResolver(stream));
    }

    /**
     * See the developer guide, "Generation and temporal mathematics — EffectDefinition".
     * @return validated preferred values, including documented exact-mode fallbacks
     * @throws IllegalArgumentException if preferred generation is unsupported
     */
    public P createPreferredParameters() {
        return createResolvedParameters(ParameterChoices.preferred(), 0, SamplingOptions.defaults());
    }

    /**
     * Samples all parameters with the inherited preferred-weighted policy.
     * See the developer guide, "Generation and temporal mathematics — EffectDefinition".
     * @param seed parameter-generation seed
     * @return validated parameters in the automatic artistic ranges
     * @throws IllegalArgumentException if automatic generation is unsupported
     */
    public P sampleParameters(long seed) {
        return createResolvedParameters(ParameterChoices.random(), seed, SamplingOptions.defaults());
    }
}
