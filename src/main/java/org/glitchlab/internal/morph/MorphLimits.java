package org.glitchlab.internal.morph;

/**
 * Configurable element-count ceilings for morph allocation, separate from export work limits.
 * These are existing project resource policies, not guarantees that a JVM has enough heap.
 */
public final class MorphLimits {
    /** Maximum number of packed ARGB pixels in one rendered frame. */
    private static final long DEFAULT_OUTPUT_PIXELS = 32_000_000L;
    /** Maximum total number of stored x and y float samples across all trajectory frames. */
    private static final long DEFAULT_TRAJECTORY_COORDINATES = 32_000_000L;

    /**
     * Prevents instantiation of this static resource-limit utility.
     * See the developer guide, "Voronoi preparation, assignment and motion — MorphLimits".
     */
    private MorphLimits() { }

    /** Returns the configured output raster limit, capped below Java array capacity.
     * @return maximum packed ARGB pixel count
     */
    public static long outputPixelLimit() {
        return Math.min(readPositiveAllocationLimit("glitchlab.maxMorphOutputPixels", DEFAULT_OUTPUT_PIXELS), Integer.MAX_VALUE - 8L);
    }

    /** Returns the configured total trajectory coordinate limit.
     * @return maximum retained float coordinate count
     */
    public static long trajectoryCoordinateLimit() {
        return readPositiveAllocationLimit("glitchlab.maxMorphTrajectoryCoordinates", DEFAULT_TRAJECTORY_COORDINATES);
    }

    /** Reads a positive count for a numerical allocation policy.
     * @param name JVM property
     * @param fallback default count
     * @return configured count
     */
    private static long readPositiveAllocationLimit(String name, long fallback) {
        long value = Long.parseLong(System.getProperty(name, Long.toString(fallback)));
        if (value < 1) throw new IllegalArgumentException("Invalid positive limit: " + name);
        return value;
    }

    /**
     * Checks the output dimensions before calculating their product. Dividing
     * the limit by the height avoids overflow even for very large long inputs.
     * See the developer guide, "Voronoi preparation, assignment and motion — MorphLimits".
     * @param width output width in pixels
     * @param height output height in pixels
     * @return number of output pixels, within the configured allocation ceiling
     * @throws IllegalArgumentException if either dimension is nonpositive or the product exceeds the ceiling
     */
    public static long validateAndCountOutputPixels(long width, long height) {
        if (width < 1 || height < 1 || width > outputPixelLimit() / height) {
            throw new IllegalArgumentException("Output pixel budget exceeded; reduce output dimensions");
        }
        return width * height;
    }
}
