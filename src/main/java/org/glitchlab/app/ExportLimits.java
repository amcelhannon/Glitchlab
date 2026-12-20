package org.glitchlab.app;

import javax.imageio.ImageIO;
import javax.imageio.stream.FileImageInputStream;
import java.io.IOException;
import java.nio.file.Path;

/** Configurable application-only work guards; estimates count pixels, not compressed disk bytes. */
final class ExportLimits {
    /** Prevents instantiation of this application-only limit utility. */
    private ExportLimits() { }

    /** Reads the frame work limit.
     * @return configured maximum number of exported frames
     */
    static long frameLimit() { return limit("glitchlab.maxExportFrames", 10_001); }
    /** Reads the total pixel work limit.
     * @return configured maximum aggregate pixel work
     */
    static long pixelLimit() { return limit("glitchlab.maxExportPixels", 2_000_000_000L); }
    /** Reads the per-image pixel limit.
     * @return configured maximum decoded pixels per source image
     */
    static long inputLimit() { return limit("glitchlab.maxInputPixels", 32_000_000L); }

    /** Reads the combined contact-sheet and thumbnail allocation limit.
     * @return maximum pixels retained for one comparison grid, excluding source frames
     */
    static long comparisonPixelLimit() { return limit("glitchlab.maxComparisonPixels", 32_000_000L); }

    /** Reads the encoded input byte limit.
     * @return configured encoded-byte limit, capped below array capacity
     */
    static int encodedInputLimit() { return (int) Math.min(limit("glitchlab.maxEncodedInputBytes", 128L * 1024 * 1024), Integer.MAX_VALUE - 8L); }

    /** Reads a positive JVM property or its default.
     * @param key property name
     * @param fallback default positive limit
     * @return configured positive limit
     */
    private static long limit(String key, long fallback) {
        String value = System.getProperty(key);
        if (value == null) return fallback;
        try {
            long result = Long.parseLong(value);
            if (result > 0) return result;
        } catch (NumberFormatException ignored) { /* Report the setting below. */ }
        throw new IllegalArgumentException("Invalid positive limit: " + key);
    }

    /**
     * Counts output samples from zero through the exact requested endpoint. The last
     * interval may be shorter than one frame period. A positive duration needs two
     * samples even when the duration-times-FPS product underflows to zero.
     * @param duration finite nonnegative output duration in seconds
     * @param fps finite positive requested frame rate
     * @return frame count including both endpoints
     * @throws IllegalArgumentException if the schedule exceeds the export limit
     */
    static int calculateFrameCount(double duration, double fps) {
        if (!Double.isFinite(duration) || duration < 0 || !Double.isFinite(fps) || fps <= 0) {
            throw new IllegalArgumentException("Finite nonnegative duration and positive FPS required");
        }
        double intervals = Math.ceil(duration * fps);
        if (!Double.isFinite(intervals) || intervals >= Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Export frame count exceeds integer capacity");
        }
        int count = duration == 0 ? 1 : Math.max(2, (int) intervals + 1);
        // Use actual sample boundaries rather than a rounded multiplication at an exact endpoint.
        if (count > 2 && (count - 2) / fps >= duration) count--;
        else if ((count - 1) / fps < duration) {
            if (count == Integer.MAX_VALUE) throw new IllegalArgumentException("Export frame count exceeds integer capacity");
            count++;
        }
        checkFrames(count);
        return count;
    }

    /** Rejects an empty or excessively large export schedule.
     * @param frames aggregate planned frame count
     */
    static void checkFrames(long frames) {
        if (frames < 1 || frames > frameLimit()) throw new IllegalArgumentException("Export frame limit exceeded: " + frames);
    }

    /** Accumulates planned pixel work, checking the limit before multiplication.
     * @param total previously accumulated work
     * @param pixels pixels per image
     * @param copies number of image operations
     * @return updated work estimate
     */
    static long addPixels(long total, long pixels, long copies) {
        long limit = pixelLimit();
        if (total > limit || pixels < 1 || copies < 1 || pixels > (limit - total) / copies)
            throw new IllegalArgumentException("Export pixel-work limit exceeded");
        return total + pixels * copies;
    }

    /** Reads image dimensions without decoding the entire raster.
     * @param path encoded image file
     * @return validated image dimensions
     * @throws IOException if the image cannot be inspected
     */
    static Dimensions inspect(Path path) throws IOException {
        try (var stream = new FileImageInputStream(path.toFile())) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new IOException("Unsupported image: " + path);
            var reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                var size = new Dimensions(reader.getWidth(0), reader.getHeight(0));
                validateDimensions(size, path);
                return size;
            } finally { reader.dispose(); }
        }
    }

    /** Rejects invalid dimensions or an excessive decoded pixel count.
     * @param size decoded image dimensions
     * @param path source path for diagnostics
     */
    static void validateDimensions(Dimensions size, Path path) {
        if (size.width() < 1 || size.height() < 1 || size.pixels() > Math.min(inputLimit(), Integer.MAX_VALUE - 8L))
            throw new IllegalArgumentException("Input image pixel limit exceeded: " + path);
    }

    /** Image dimensions before full raster allocation.
     * @param width horizontal pixels
     * @param height vertical pixels
     */
    record Dimensions(int width, int height) {
        /** Calculates the decoded pixel count.
         * @return pixel count using long multiplication to avoid integer overflow
         */
        long pixels() { return (long) width * height; }
    }
}
