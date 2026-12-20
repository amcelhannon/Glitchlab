package org.glitchlab.api;

import org.glitchlab.internal.ImageSupport;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Objects;

/**
 * Applies a list of effects in order. Each effect receives the previous effect's output.
 * Each step handles its own optional spatial restriction before the next step runs.
 * The pipeline stores no images or settings between calls.
 * Each step checks its result before applying a region restriction.
 * Custom effects remain responsible for following the FrameEffect contract.
 */
public final class EffectPipeline {

    /**
     * Prevents construction of this stateless execution utility.
     * See the developer guide, "Shared resources and effect contracts — EffectPipeline".
     */
    private EffectPipeline() {}

    /**
     * Applies the given effects in order, or copies the input if there are none.
     *
     * See the developer guide, "Shared resources and effect contracts — EffectPipeline".
     * @param input original image, which is left unchanged
     * @param steps effects in the order they should be applied
     * @return an independently owned result, even when the list is empty
     * @throws NullPointerException if the input, list, or any step is null
     * @throws IllegalStateException if an effect returns an invalid image
     */
    public static BufferedImage apply(BufferedImage input, List<EffectStep<?>> steps) {
        Objects.requireNonNull(input, "input");
        List<EffectStep<?>> orderedSteps = List.copyOf(steps);

        // The caller can edit the result without changing the original, even with no effects.
        if (orderedSteps.isEmpty()) {
            return ImageSupport.createARGBCopy(input);
        }

        BufferedImage current = input;

        for (EffectStep<?> step : orderedSteps) {
            current = step.applyWithOriginalImage(current, input);
        }

        return current;
    }
}
