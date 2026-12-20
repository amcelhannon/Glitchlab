package org.glitchlab.internal;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Objects;

/**
 * Copies images into Glitch Lab's processing format and provides direct access
 * to the pixel arrays of those copies.
 * These helpers are for internal use, not part of the public API.
 */
public final class ImageSupport {
    /**
     * Prevents creation of instances of this utility class.
     * See the developer guide, "Shared resources and effect contracts — ImageSupport".
     */
    private ImageSupport() {}

    /**
     * Copies an image into Glitch Lab's standard processing format: one integer
     * per pixel, containing four 8-bit channels [alpha, red, green, blue].
     * BufferedImage.getRGB converts the input to Java's default sRGB color space
     * and 8-bit channel values if necessary. We copy those values directly to
     * preserve RGB values even when a pixel is fully transparent.
     * The original image is not modified. This method does not read or write files.
     * Higher-precision samples and the original color space are not retained.
     *
     * See the developer guide, "Shared resources and effect contracts — ImageSupport".
     * @param input image to copy
     * @return new TYPE_INT_ARGB image with independent pixel storage
     * @throws NullPointerException if input is null
     */
    public static BufferedImage createARGBCopy(BufferedImage input) {
        Objects.requireNonNull(input, "input");
        int width = input.getWidth();
        int height = input.getHeight();

        BufferedImage output = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        input.getRGB(0, 0, width, height, getWritableARGBPixels(output), 0, width);

        return output;
    }

    /**
     * Returns the image's writable pixel array, not a new array. Writing to
     * this array directly changes the image without calling setRGB for each pixel.
     * Use only with a standard TYPE_INT_ARGB image created by createARGBCopy() or by
     * new BufferedImage(width, height, TYPE_INT_ARGB). In these images, rows
     * are consecutive in the array, with no unused entries between them.
     * Do not pass cropped views (subimages) or custom rasters: their first pixel
     * may start elsewhere in the array, or their rows may have extra entries.
     * This method does not check these requirements or establish image ownership;
     * the caller must ensure the image is safe to modify.
     *
     * See the developer guide, "Shared resources and effect contracts — ImageSupport".
     * @param image independently allocated standard TYPE_INT_ARGB image
     * @return the image's existing writable pixel array in row order
     */
    public static int[] getWritableARGBPixels(BufferedImage image) {
        return ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
    }
}
