package org.glitchlab.api;

import java.awt.image.BufferedImage;

/**
 * The common interface for effects that transform a single image.
 *
 * An effect must return a new image with independent pixel storage, without modifying or retaining the input.
 * EffectStep checks the returned image for common violations, including detectable shared pixel buffers.
 * These checks cannot guarantee that a custom implementation follows every requirement.
 * Given the same input, parameters, seed and time, it must produce the same result.
 * Ordinary frame effects must not depend on the order in which frames are rendered.
 * Implementations shared between threads must support simultaneous calls safely.
 *
 * @param <P> the effect's immutable parameter type
 */
@FunctionalInterface
public interface FrameEffect<P> {

    /**
     * Applies this effect to an image without modifying it.
     *
     * @param input image to transform; the caller must not modify it during processing
     * @param parameters the settings specific to this effect
     * @param context renderer seed, elapsed time and optional integrated cycles; effects may ignore unused values
     * @return a new TYPE_INT_ARGB image of the same dimensions, with independent pixel storage
     * @throws NullPointerException if any argument is null
     */
    BufferedImage apply(BufferedImage input, P parameters, EffectContext context);
}
