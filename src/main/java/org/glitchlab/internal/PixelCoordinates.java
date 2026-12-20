package org.glitchlab.internal;

/**
 * Shared coordinate addressing and source sampling for row-major pixel arrays.
 * A coordinate ID is not an array index: an ID identifies a feature independently
 * of image width, while an index locates a pixel within one particular array.
 * Each sampling method has an explicit edge policy. Arrays must contain the full
 * image in row order, with positive dimensions; these inner-loop helpers do not
 * revalidate the array on each call. See the Java Language Specification, sections
 * 4.2.1 and 15.19, for integer widths and shifts, and Math.floorMod for wrapping.
 * https://docs.oracle.com/javase/specs/jls/se21/html/
 * https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/lang/Math.html
 */
public final class PixelCoordinates {
    /**
     * Prevents creation of instances of this utility class.
     * See the developer guide, "Shared resources and effect contracts — PixelCoordinates".
     */
    private PixelCoordinates() {}

    /**
     * Combines a column and row (or two logical feature indices) into a unique long.
     * See the developer guide, "Shared resources and effect contracts — PixelCoordinates".
     * @param column value stored in the lower 32 bits, including negative int values
     * @param row value stored in the upper 32 bits, including negative int values
     * @return identifier independent of image width; not an array index
     */
    public static long packCoordinates(int column, int row) {
        // Java int is 32 bits and long is 64 bits. Shift the row into the upper half.
        // Convert the column to an unsigned long so a negative column cannot fill
        // the upper half with sign bits. OR then joins the two disjoint halves.
        return ((long) row << Integer.SIZE) | Integer.toUnsignedLong(column);
    }

    /**
     * Reads an original pixel, using a fallback outside the image.
     *
     * See the developer guide, "Shared resources and effect contracts — PixelCoordinates".
     * @param source original packed ARGB pixels in row order
     * @param width image width in pixels
     * @param height image height in pixels
     * @param x horizontal pixel coordinate
     * @param y vertical pixel coordinate
     * @param original fallback ARGB pixel
     * @return the pixel at the requested position or the fallback
     */
    public static int getPixelOrFallback(int[] source, int width, int height, long x, long y, int original) {
        if (x < 0 || x >= width || y < 0 || y >= height) {
            return original;
        }

        return source[(int) y * width + (int) x];
    }

    /**
     * Reads a pixel with opposite-edge wrapping, including negative coordinates.
     * See the developer guide, "Shared resources and effect contracts — PixelCoordinates".
     * @param source packed ARGB array in row order, width * height elements
     * @param width positive image width
     * @param height positive image height
     * @param x requested column, possibly outside the image
     * @param y requested row, possibly outside the image
     * @return packed pixel at the wrapped coordinates
     */
    public static int getWrappedPixel(int[] source, int width, int height, long x, long y) {
        // floorMod gives a nonnegative remainder even for a negative coordinate.
        // A position one pixel left of the image therefore reads its last column.
        int wrappedX = (int) Math.floorMod(x, (long) width);
        int wrappedY = (int) Math.floorMod(y, (long) height);
        return source[wrappedY * width + wrappedX];
    }

    /**
     * Chooses between opposite-edge wrapping and an unchanged destination pixel at an edge.
     * See the developer guide, "Shared resources and effect contracts — PixelCoordinates".
     * @param source packed ARGB array in row order
     * @param width positive image width
     * @param height positive image height
     * @param x requested column
     * @param y requested row
     * @param original fallback pixel at the destination
     * @param wrap true to wrap; false to return the fallback for outside coordinates
     * @return sampled packed ARGB pixel
     */
    public static int getPixelWithEdgePolicy(int[] source, int width, int height, long x, long y,
                                             int original, boolean wrap) {
        if (wrap) {
            return getWrappedPixel(source, width, height, x, y);
        }
        return getPixelOrFallback(source, width, height, x, y, original);
    }

    /**
     * Returns the requested source pixel, or the unshifted pixel if the request lies outside the image.
     *
     * See the developer guide, "Shared resources and effect contracts — PixelCoordinates".
     * @param row original ARGB pixel row
     * @param sourceX requested integer position, possibly outside the row
     * @param destinationX valid output position in the same row
     * @return selected packed ARGB pixel
     */
    public static int getRowPixelOrFallback(int[] row, long sourceX, int destinationX) {
        if (sourceX < 0 || sourceX >= row.length) {
            return row[destinationX];
        }
        return row[(int) sourceX];
    }

    /**
     * Returns the packed ARGB integer at the requested coordinates.
     * Nonnegative coordinates beyond the right or bottom edge use the nearest
     * edge pixel to fill partial blocks. Negative coordinates are not supported.
     * See the developer guide, "Shared resources and effect contracts — PixelCoordinates".
     * @param pixels image's packed ARGB values
     * @param width image width
     * @param height image height
     * @param x nonnegative requested column
     * @param y nonnegative requested row
     * @return packed ARGB integer containing alpha, red, green and blue
     */
    public static int getPixelAtClampedCoordinates(int[] pixels, int width, int height, int x, int y) {
        return pixels[Math.min(y, height - 1) * width + Math.min(x, width - 1)];
    }

    /**
     * Keeps a proposed source coordinate inside the permitted inclusive interval.
     *
     * See the developer guide, "Shared resources and effect contracts — PixelCoordinates".
     * @param coordinate proposed coordinate; long avoids overflow when adding a shift
     * @param minimum earliest permitted coordinate (not greater than maximum)
     * @param maximum latest permitted coordinate
     * @return nearest permitted coordinate
     */
    public static int clampSourceCoordinate(long coordinate, int minimum, int maximum) {
        return (int) Math.max(minimum, Math.min(maximum, coordinate));
    }
}
