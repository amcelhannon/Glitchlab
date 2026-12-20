package org.glitchlab.api;

import java.awt.image.BufferedImage;
import java.util.Objects;

/**
 * Groups an effect with its parameters and an renderer seed, elapsed time and optional accumulated cycles.
 * The three-argument constructor selects the entire image. A smaller region limits where changes are kept.
 * This is a configured invocation at a particular time, not a saved recipe.
 *
 * @param <P> the parameter type accepted by this effect
 * @param effect effect to apply
 * @param parameters settings accepted by the effect
 * @param context renderer seed, elapsed time and optional accumulated cycles
 * @param region nonnull area where changes are allowed
 */
public record EffectStep<P>(FrameEffect<P> effect, P parameters, EffectContext context,
                            EffectRegion region) {

    /**
     * Creates a configured effect invocation.
     *
     * See the developer guide, "Shared resources and effect contracts — EffectStep".
     * @param effect effect to apply
     * @param parameters settings accepted by the effect
     * @param context renderer seed, elapsed time and optional accumulated cycles
     * @param region area where changes are allowed, or FULL_IMAGE for no restriction
     * @throws NullPointerException if any argument is null
     */
    public EffectStep {
        Objects.requireNonNull(effect, "effect");
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(region, "region");
    }

    /**
     * Creates a configured effect that applies to the entire image.
     *
     * See the developer guide, "Shared resources and effect contracts — EffectStep".
     * @param effect effect to apply
     * @param parameters settings accepted by the effect
     * @param context renderer seed, elapsed time and optional accumulated cycles
     * @throws NullPointerException if any argument is null
     */
    public EffectStep(FrameEffect<P> effect, P parameters, EffectContext context) {
        this(effect, parameters, context, EffectRegion.FULL_IMAGE);
    }

    /**
     * Applies the configured effect using its stored settings and context.
     *
     * @param input image to process without modification
     * @return a new ARGB image of the same dimensions
     * @throws NullPointerException if input is null
     * @throws IllegalStateException if the effect returns an invalid image or shares a detectable pixel buffer
     */
    public BufferedImage apply(BufferedImage input) {
        return applyWithOriginalImage(input, input);
    }

    /**
     * Applies a step while also protecting the initial input of an effect pipeline.
     * Checks the effect result before a region can conceal an invalid return value.
     *
     * See the developer guide, "Shared resources and effect contracts — EffectStep".
     * @param input image supplied to this effect
     * @param original initial image supplied to the pipeline (or input for a standalone step)
     * @return a new ARGB image of the same dimensions
     * @throws NullPointerException if input is null
     * @throws IllegalStateException if the effect returns an invalid image or shares a detectable pixel buffer
     */
    BufferedImage applyWithOriginalImage(BufferedImage input, BufferedImage original) {
        Objects.requireNonNull(input, "input");
        BufferedImage processed = effect.apply(input, parameters, context);
        validateEffectOutput(input, original, processed);

        if (region.isFullImage()) {
            return processed;
        }
        return region.retainSelectedChanges(input, processed);
    }

    /**
     * Checks the result for incorrect dimensions, pixel format and detectable shared storage.
     * This cannot prove that a custom effect did not modify its input or retain a reference to it.
     *
     * See the developer guide, "Shared resources and effect contracts — EffectStep".
     * @param input image supplied to this effect
     * @param original initial image supplied to the pipeline
     * @param result image returned by the effect
     * @throws IllegalStateException if the result violates a checked part of the effect contract
     */
    private static void validateEffectOutput(BufferedImage input, BufferedImage original,
                                             BufferedImage result) {
        if (result == null
                || result.getWidth() != input.getWidth()
                || result.getHeight() != input.getHeight()
                || result.getType() != BufferedImage.TYPE_INT_ARGB) {
            throw new IllegalStateException("Effect must return a same-sized TYPE_INT_ARGB image");
        }

        // A subimage can be a different BufferedImage object backed by the same pixel buffer.
        var resultBuffer = result.getRaster().getDataBuffer();
        if (result == input || result == original
                || resultBuffer == input.getRaster().getDataBuffer()
                || resultBuffer == original.getRaster().getDataBuffer()) {
            throw new IllegalStateException("Effect must return an image with independent pixel storage");
        }
    }
}
