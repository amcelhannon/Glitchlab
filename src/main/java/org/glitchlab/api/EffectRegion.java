package org.glitchlab.api;

import org.glitchlab.internal.ImageSupport;
import org.glitchlab.internal.ParameterValidation;

import java.awt.image.BufferedImage;

/**
 * Rectangular area where an effect may change pixels, expressed as fractions of
 * the full image width and height. The left and top edges are inclusive; the
 * right and bottom edges are exclusive. A pixel is selected if its center lies
 * inside these boundaries. Equal edges select an empty region.
 *
 * @param left left edge, measured from the left [0, 1]
 * @param top top edge, measured from the top [0, 1]
 * @param right right edge, measured from the left [0, 1]
 * @param bottom bottom edge, measured from the top [0, 1]
 */
public record EffectRegion(double left, double top, double right, double bottom) {
    // A pixel center is halfway between its two edges.
    private static final double PIXEL_CENTER_OFFSET = 0.5;

    /** Region that allows changes to every pixel. */
    public static final EffectRegion FULL_IMAGE = new EffectRegion(0, 0, 1, 1);

    /**
     * Creates a rectangular region within the image.
     *
     * See the developer guide, "Shared resources and effect contracts — EffectRegion".
     * @throws IllegalArgumentException if an edge is outside [0, 1], is not finite,
     *                                  or the edges are in reverse order
     */
    public EffectRegion {
        ParameterValidation.validateNormalizedValue(left, "left");
        ParameterValidation.validateNormalizedValue(top, "top");
        ParameterValidation.validateNormalizedValue(right, "right");
        ParameterValidation.validateNormalizedValue(bottom, "bottom");
        if (left > right || top > bottom) {
            throw new IllegalArgumentException("Region edges are in reverse order");
        }
    }

    /**
     * See the developer guide, "Shared resources and effect contracts — EffectRegion".
     * @return whether the region includes the entire image
     */
    public boolean isFullImage() {
        return left == 0 && top == 0 && right == 1 && bottom == 1;
    }

    /**
     * Keeps processed pixels inside this region and original pixels outside it.
     * The effect has already processed the entire image, so its sampling and
     * proportional parameters are unaffected by the selected region.
     *
     * See the developer guide, "Shared resources and effect contracts — EffectRegion".
     * @param original image before applying the effect
     * @param processed image after applying the effect, of the same dimensions
     * @return a new ARGB image containing the selected changes
     */
    BufferedImage retainSelectedChanges(BufferedImage original, BufferedImage processed) {
        int width = original.getWidth();
        int height = original.getHeight();
        int startColumn = calculateFirstPixelIndexAtOrBeyondEdge(left, width);
        int endColumnExclusive = calculateFirstPixelIndexAtOrBeyondEdge(right, width);
        int startRow = calculateFirstPixelIndexAtOrBeyondEdge(top, height);
        int endRowExclusive = calculateFirstPixelIndexAtOrBeyondEdge(bottom, height);

        BufferedImage result = ImageSupport.createARGBCopy(original);
        int selectedWidth = endColumnExclusive - startColumn;
        int selectedHeight = endRowExclusive - startRow;
        if (selectedWidth == 0 || selectedHeight == 0) {
            return result;
        }

        int[] pixels = ImageSupport.getWritableARGBPixels(result);
        // Copy the selected rectangle into the original image copy, leaving outside pixels unchanged.
        processed.getRGB(startColumn, startRow, selectedWidth, selectedHeight,
                pixels, startRow * width + startColumn, width);
        return result;
    }

    /**
     * Finds the first pixel index whose center is at or beyond an edge.
     * The edge is measured as a fraction of the full image dimension.
     * At a left or top edge, this index is included; at a right or bottom edge,
     * it is excluded. An edge beyond the final pixel center returns dimension.
     *
     * See the developer guide, "Shared resources and effect contracts — EffectRegion".
     * @param edge fraction of the full image dimension [0, 1]
     * @param dimension number of pixels along that axis
     * @return inclusive starting or exclusive ending pixel index [0, dimension]
     */
    private static int calculateFirstPixelIndexAtOrBeyondEdge(double edge, int dimension) {
        // Pixel i has its center at i + 0.5. Solve i + 0.5 >= edge * dimension
        // and round up to the first whole index satisfying the inequality.
        // Rounding down could select a pixel whose center lies before the edge.
        return Math.clamp((int) Math.ceil(edge * dimension - PIXEL_CENTER_OFFSET), 0, dimension);
    }
}
