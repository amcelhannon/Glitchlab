package org.glitchlab.api.morph;

import java.awt.Dimension;
import java.awt.image.BufferedImage;
import org.glitchlab.api.generation.EffectDefinition.PreparationRequest;
import java.util.Objects;
import org.glitchlab.api.EffectContext;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.api.generation.PreparationInputs;
import org.glitchlab.internal.ParameterValidation;

/**
 * Prepared frame-effect adapter for Voronoi morphing. Owns a fixed immutable plan;
 * each invocation samples its geometry at the requested progress. It never evaluates
 * a stack, schedules media, or repeats assignment or motion simulation.
 * See the developer guide, "Voronoi morph — prepared composition".
 */
public final class VoronoiMorphEffect implements FrameEffect<VoronoiMorphEffect.Parameters> {
    /** Selects which source cell colors are used during execution. */
    public enum ContentMode {
        /** Preserve the captured source cell colors throughout playback. */
        FIXED_IMAGE,
        /** Sample incoming frame colors on the fixed prepared grid at every invocation. */
        LIVE_MAPPING
    }

    /**
     * Fixed preparation and reference configuration. Capture uses output time; target
     * time refers directly to the target media. A coordinator resolves those references.
     * Physical preparation is independent of output resolution.
     * @param preparation physical preparation settings
     * @param targetSource logical target source identifier
     * @param targetTimeSeconds nonnegative target-media time in seconds
     * @param captureTimeSeconds nonnegative output capture time in seconds
     * @param contentMode captured or live source colors
     */
    public record MorphConfiguration(
            @ParameterInfo(description = "Fixed physical preparation settings.")
            VoronoiMorphParameters preparation,
            @ParameterInfo(description = "Logical target source identifier, not a file path.",
                    technicalNote = "Must not be blank.")
            String targetSource,
            @ParameterInfo(description = "Reference time on target media's own clock.", unit = "seconds",
                    minimum = MINIMUM_REFERENCE_TIME_SECONDS, technicalNote = "Actual target duration checked during preparation.")
            double targetTimeSeconds,
            @ParameterInfo(description = "Time on the recipe output clock for capturing preceding effects.", unit = "seconds",
                    minimum = MINIMUM_REFERENCE_TIME_SECONDS, technicalNote = "Recipe duration checked during preparation.")
            double captureTimeSeconds,
            @ParameterInfo(description = "Use captured source colors or sample the incoming frame on the fixed grid.")
            ContentMode contentMode) {
        private static final double MINIMUM_REFERENCE_TIME_SECONDS = 0.0;
        /**
         * Validates required references and clocks before preparation.
         * @param preparation physical settings, not null
         * @param targetSource nonblank logical target identifier
         * @param targetTimeSeconds finite nonnegative target-media time
         * @param captureTimeSeconds finite nonnegative output time
         * @param contentMode source color mode, not null
         * @throws IllegalArgumentException if an identifier or time is invalid
         * @throws NullPointerException if an object argument is null
         */
        public MorphConfiguration {
            Objects.requireNonNull(preparation, "preparation");
            Objects.requireNonNull(targetSource, "targetSource");
            Objects.requireNonNull(contentMode, "contentMode");
            if (targetSource.isBlank() || !Double.isFinite(targetTimeSeconds) || targetTimeSeconds < MINIMUM_REFERENCE_TIME_SECONDS
                    || !Double.isFinite(captureTimeSeconds) || captureTimeSeconds < MINIMUM_REFERENCE_TIME_SECONDS) {
                throw new IllegalArgumentException("Morph target identifier and reference times must be valid");
            }
        }
    }

    /**
     * Typed configuration of a morph at a particular progress.
     * @param configuration fixed preparation and reference settings
     * @param progress normalized physical trajectory position in [0, 1]
     */
    public record Parameters(
            @ParameterInfo(description = "Preparation and reference settings; fixed across keyframes.")
            MorphConfiguration configuration,
            @ParameterInfo(description = "Position along the prepared morph trajectory.", unit = "fraction",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE,
                    maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE)
            double progress) {
        /**
         * Validates a requested progress without preparing or rendering anything.
         * @param configuration fixed morph configuration, not null
         * @param progress normalized physical trajectory position
         * @throws IllegalArgumentException if progress is not in [0, 1]
         * @throws NullPointerException if configuration is null
         */
        public Parameters {
            Objects.requireNonNull(configuration, "configuration");
            ParameterValidation.validateNormalizedValue(progress, "Morph progress");
        }
    }

    /** Fixed reference and preparation configuration used when binding. */
    private final MorphConfiguration configuration;
    /** Immutable captured source colors, assignment and physical trajectory. */
    private final VoronoiMorphPlan plan;

    /**
     * Retains the immutable plan and the dimensions of its captured input reference.
     * @param configuration fixed settings used during preparation
     * @param plan immutable prepared physical trajectory and captured colors
     */
    private VoronoiMorphEffect(MorphConfiguration configuration, VoronoiMorphPlan plan) {
        this.configuration = configuration;
        this.plan = plan;
    }

    /**
     * Describes this occurrence's reference times and retained array payload before
     * any reference is captured. Progress does not affect physical preparation.
     * @param initial first keyframe parameters
     * @param sourceDimensions composed frame dimensions in pixels, borrowed read-only
     * @return reference and memory requirements for the coordinator
     * @throws IllegalArgumentException if a resource ceiling is exceeded
     * @throws NullPointerException if an argument is null
     */
    public static PreparationRequest createPreparationRequest(Parameters initial, Dimension sourceDimensions) {
        var configuration = initial.configuration();
        return new PreparationRequest(configuration.targetSource(), configuration.targetTimeSeconds(),
                configuration.captureTimeSeconds(), VoronoiMorph.calculateRetainedBytes(
                        sourceDimensions.width, sourceDimensions.height, configuration.preparation()));
    }

    /**
     * Prepares a morph effect once using the already-resolved preceding-stage and target references.
     * The references are borrowed during preparation; neither mutable image is retained.
     * The coordinator must supply the correct capture content and preparation seed.
     * @param initial initial keyframe parameters; progress does not affect preparation
     * @param inputs borrowed resolved reference images and deterministic assignment seed
     * @return independently prepared VoronoiMorphEffect for this occurrence
     * @throws IllegalArgumentException if preparation exceeds a resource limit
     * @throws NullPointerException if an argument is null
     */
    public static VoronoiMorphEffect prepareMorphEffect(Parameters initial, PreparationInputs inputs) {
        Objects.requireNonNull(initial, "initial");
        Objects.requireNonNull(inputs, "inputs");
        var configuration = initial.configuration();
        var source = inputs.sourceReference();
        var plan = VoronoiMorph.prepareMorphPlan(source, inputs.targetReference(),
                configuration.preparation(), inputs.preparationSeed());
        return new VoronoiMorphEffect(configuration, plan);
    }

    /**
     * Renders the configured progress at the incoming frame dimensions. Fixed-image
     * mode uses captured cell colors; live mode resamples incoming colors to the
     * prepared source grid using the same independent-axis fit as capture. Each sampled
     * color stays attached to its original source-site index, so only colors change,
     * not the prepared assignment or motion. Neither mode modifies the input or blends
     * colors during rasterization. Independent local workspaces permit concurrent calls.
     * @param input incoming same-sized frame, borrowed read-only
     * @param parameters evaluated morph parameters with unchanged preparation settings
     * @param context execution context (progress already determines the motion sample)
     * @return independently owned same-sized TYPE_INT_ARGB image
     * @throws IllegalArgumentException if dimensions or preparation settings differ from the binding
     * @throws NullPointerException if an argument is null
     */
    @Override
    public BufferedImage apply(BufferedImage input, Parameters parameters, EffectContext context) {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(context, "context");
        if (!configuration.equals(parameters.configuration())) {
            throw new IllegalArgumentException("Morph parameters do not match the bound preparation configuration");
        }
        if (input.getWidth() != plan.outputWidth() || input.getHeight() != plan.outputHeight()) {
            throw new IllegalArgumentException("Incoming frame dimensions differ from the prepared reference");
        }
        return configuration.contentMode() == ContentMode.LIVE_MAPPING
                ? plan.renderAtProgressWithLiveColors(input, parameters.progress())
                : plan.renderAtProgress(parameters.progress());
    }
}
