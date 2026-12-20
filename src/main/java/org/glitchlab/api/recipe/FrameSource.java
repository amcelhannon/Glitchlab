package org.glitchlab.api.recipe;

import java.awt.image.BufferedImage;
import org.glitchlab.internal.ImageSupport;

/**
 * In-memory, seekable provider of stable image or video content. Dimensions and duration
 * remain constant for the provider's lifetime. Time zero and the exact duration are
 * valid sample times; a duration of zero denotes a still image. A video provider
 * determines deterministic frame selection, including its final frame at the endpoint.
 * A frame returned by frameAt is borrowed unless a provider explicitly promises
 * independent ownership. Providers may overwrite the same mutable buffer on later
 * requests. The recipe runtime synchronizes on the provider instance for both retrieval
 * and copying, so another cooperating request cannot overwrite the buffer mid-copy.
 * External consumers must use that same monitor when retrieving or accessing borrowed
 * frames; copy a frame under the lock before keeping it. Providers must not independently
 * mutate aliased backing storage under different monitors or perform asynchronous
 * writes that bypass the lock. Metadata must be stable and safe to read without locking.
 * Decoding, files and provider lifetime remain the caller's responsibility.
 */
public interface FrameSource {
    /** Declares the invariant horizontal size of every provided frame.
     * @return fixed positive frame width in pixels
     */
    int width();

    /** Declares the invariant vertical size of every provided frame.
     * @return fixed positive frame height in pixels
     */
    int height();

    /** Defines the inclusive endpoint of this media clock.
     * @return finite nonnegative media duration in seconds; zero for a still
     */
    double durationSeconds();

    /**
     * Retrieves content at a valid media time without depending on earlier requests.
     * @param mediaTimeSeconds finite time in [0, durationSeconds()]
     * @return nonnull image of the declared dimensions, stable under the provider lock
     */
    BufferedImage frameAt(double mediaTimeSeconds);

    /**
     * Takes an independent ARGB snapshot for repeatable still-image rendering.
     * Returned frames do not expose the stored mutable image, even when requested
     * directly outside a recipe. The generic recipe runtime still snapshots them,
     * because FrameSource does not otherwise guarantee independent frame ownership.
     * @param image borrowed input, stable for the duration of this call
     * @return zero-duration provider with independent ownership
     * @throws NullPointerException if image is null
     */
    static FrameSource fromStillImage(BufferedImage image) {
        BufferedImage snapshot = ImageSupport.createARGBCopy(image);
        return new FrameSource() {
            /** Reads the captured width.
             * @return snapshot width in pixels
             */
            @Override public int width() { return snapshot.getWidth(); }
            /** Reads the captured height.
             * @return snapshot height in pixels
             */
            @Override public int height() { return snapshot.getHeight(); }
            /** Defines the still-image clock.
             * @return zero, because this provider represents one still image
             */
            @Override public double durationSeconds() { return 0; }
            /**
             * Copies the stored snapshot so callers cannot change future frames.
             * @param mediaTimeSeconds zero, the only valid still-media time
             * @return independent image
             * @throws IllegalArgumentException if time is not zero
             */
            @Override public BufferedImage frameAt(double mediaTimeSeconds) {
                if (mediaTimeSeconds != 0) throw new IllegalArgumentException("Still media time must be zero");
                return ImageSupport.createARGBCopy(snapshot);
            }
        };
    }
}
