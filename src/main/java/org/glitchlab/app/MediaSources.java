package org.glitchlab.app;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.ArrayList;
import java.util.Comparator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Locale;
import org.glitchlab.api.recipe.FrameSource;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** Loads still images, image sequences and native video into seekable frame providers.
 * Native video is decoded once to temporary, lossless PNG files. The session owns
 * those files until close; the core library sees only the in-memory FrameSource contract.
 */
final class MediaSources implements AutoCloseable {
    /** Bounded FFprobe JSON size, even when the caller increases frame limits. */
    private static final int MAX_PROBE_BYTES = 64 * 1024 * 1024;
    /** Scratch directories containing decoded video frames, never caller-owned files. */
    private final List<Path> scratchDirectories = new ArrayList<>();

    /** Associates native main-source providers with the original container and clock origin. */
    private final java.util.IdentityHashMap<FrameSource, NativeAudio> nativeAudio = new java.util.IdentityHashMap<>();

    /** Audio metadata needed by application export, not by the core frame provider.
     * @param path original container path
     * @param videoStartSeconds absolute timestamp of the first displayed video frame
     */
    record NativeAudio(Path path, double videoStartSeconds) { }

    /** Retrieves native audio metadata, if this provider came from a native container.
     * @param source main source provider
     * @return container metadata or null for still/sequence sources
     */
    NativeAudio getNativeAudio(FrameSource source) { return nativeAudio.get(source); }

    /** Creates a media-loading session with no decoded resources yet. */
    MediaSources() { }

    /**
     * Opens still images and directories using the existing image loader, otherwise
     * opens a local native video. A recognized but invalid image is not retried as video.
     * @param path selected local media file or directory
     * @param sequenceFps required only for an image-sequence directory
     * @return seekable provider valid until this session closes
     * @throws IOException if media cannot be inspected or decoded
     */
    FrameSource openMediaSource(Path path, double sequenceFps) throws IOException {
        if (Files.isDirectory(path)) return openFrameSource(path, sequenceFps);
        if (!Files.isRegularFile(path)) throw new IOException("Media file does not exist: " + path);
        try {
            ExportLimits.inspect(path);
        } catch (IOException unsupportedImage) {
            return openVideoSource(path);
        }
        return openFrameSource(path, sequenceFps);
    }

    /**
     * Inspects presentation timestamps and decodes all video frames to a bounded
     * on-disk snapshot. FFprobe timestamps are integer ticks in the stream time base;
     * subtract the first tick before conversion so a nonzero container start is not
     * confused with the recipe's zero-based media clock. Variable frame spacing is
     * preserved. The final frame remains available through its declared duration.
     * @param path existing local video file
     * @return provider whose decoded files remain valid until close
     * @throws IOException if timestamps, stream dimensions or decoded frames are inconsistent
     */
    private FrameSource openVideoSource(Path path) throws IOException {
        Path source = path.toRealPath();
        var mapper = new ObjectMapper();
        // Validate stream dimensions before asking FFprobe to decode frame metadata.
        String streamMetadata = FFmpegProcess.runCommand(List.of(FFmpegProcess.getFFprobeExecutable(),
                "-v", "error", "-protocol_whitelist", "file,pipe", "-select_streams", "v:0",
                "-show_entries", "stream=width,height,time_base", "-of", "json", source.toString()),
                FFmpegProcess.DIAGNOSTIC_LIMIT_BYTES);
        JsonNode stream = mapper.readTree(streamMetadata).path("streams").path(0);
        var dimensions = new ExportLimits.Dimensions(stream.path("width").asInt(), stream.path("height").asInt());
        ExportLimits.validateDimensions(dimensions, source);
        String frameMetadata = FFmpegProcess.runCommand(List.of(FFmpegProcess.getFFprobeExecutable(),
                "-v", "error", "-protocol_whitelist", "file,pipe", "-select_streams", "v:0",
                "-show_entries", "frame=width,height,best_effort_timestamp,duration,pkt_duration",
                "-of", "json", source.toString()), MAX_PROBE_BYTES);
        JsonNode frames = mapper.readTree(frameMetadata).path("frames");
        ExportLimits.checkFrames(frames.size());
        ExportLimits.addPixels(0, dimensions.pixels(), frames.size());
        double timeBase = parseTimeBase(stream.path("time_base").asText());
        var times = new double[frames.size()];
        long firstTick = readTimestamp(frames.path(0));
        long previousTick = firstTick;
        for (int index = 0; index < times.length; index++) {
            JsonNode frame = frames.path(index);
            if (frame.path("width").asInt() != dimensions.width()
                    || frame.path("height").asInt() != dimensions.height()) {
                throw new IOException("Native video frames must share dimensions");
            }
            long tick = readTimestamp(frame);
            if (index > 0 && tick <= previousTick) throw new IOException("Video frame timestamps must be strictly increasing");
            try {
                times[index] = Math.subtractExact(tick, firstTick) * timeBase;
            } catch (ArithmeticException invalid) {
                throw new IOException("Video timestamp span exceeds signed tick capacity", invalid);
            }
            if (!Double.isFinite(times[index]) || (index > 0 && times[index] <= times[index - 1])) {
                throw new IOException("Video timestamps exceed representable precision");
            }
            previousTick = tick;
        }
        JsonNode last = frames.path(times.length - 1);
        long finalTicks = Math.max(0, last.path("duration").asLong(last.path("pkt_duration").asLong(0)));
        double duration = times[times.length - 1] + finalTicks * timeBase;
        if (!Double.isFinite(duration)) throw new IOException("Nonfinite video duration");
        Path scratch = Files.createTempDirectory("glitchlab-video-");
        scratchDirectories.add(scratch);
        FFmpegProcess.runCommand(List.of(FFmpegProcess.getFFmpegExecutable(), "-hide_banner", "-loglevel", "error",
                "-nostdin", "-protocol_whitelist", "file,pipe", "-i", source.toString(), "-map", "0:v:0",
                "-an", "-sn", "-dn", "-fps_mode", "passthrough", "-frames:v", Long.toString((long) times.length + 1),
                "-start_number", "0", scratch.resolve("frame-%06d.png").toString()), FFmpegProcess.DIAGNOSTIC_LIMIT_BYTES);
        List<Path> decoded;
        try (var paths = Files.list(scratch)) { decoded = paths.sorted().toList(); }
        if (decoded.size() != times.length) throw new IOException("Decoded frame count differs from video timestamps");
        FrameSource provider = openTimedImageSequenceSource(decoded, times, duration);
        nativeAudio.put(provider, new NativeAudio(source, firstTick * timeBase));
        return provider;
    }

    /** Parses a positive rational stream time base reported by FFprobe.
     * @param rational numerator/denominator string
     * @return positive seconds per timestamp tick
     * @throws IOException if no usable time base was reported
     */
    private static double parseTimeBase(String rational) throws IOException {
        try {
            String[] terms = rational.split("/", -1);
            if (terms.length != 2) throw new NumberFormatException("Expected rational");
            long numerator = Long.parseLong(terms[0]);
            long denominator = Long.parseLong(terms[1]);
            if (numerator <= 0 || denominator <= 0) throw new NumberFormatException("Nonpositive time base");
            return (double) numerator / denominator;
        } catch (NumberFormatException invalid) { throw new IOException("Invalid video time base: " + rational, invalid); }
    }

    /** Reads one exact signed timestamp tick, rejecting missing or nonintegral values.
     * @param frame FFprobe frame object
     * @return best-effort presentation timestamp in stream ticks
     * @throws IOException if no usable timestamp is available
     */
    private static long readTimestamp(JsonNode frame) throws IOException {
        JsonNode timestamp = frame.path("best_effort_timestamp");
        if (!timestamp.isIntegralNumber() || !timestamp.canConvertToLong()) throw new IOException("Missing video presentation timestamp");
        return timestamp.longValue();
    }

    /** Releases decoded native video files; still images and caller paths are not deleted.
     * @throws IOException if scratch cleanup fails
     */
    @Override public void close() throws IOException {
        IOException failure = null;
        for (Path directory : scratchDirectories) {
            try (var paths = Files.walk(directory)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            } catch (IOException exception) {
                if (failure == null) failure = exception;
                else failure.addSuppressed(exception);
            }
        }
        scratchDirectories.clear();
        nativeAudio.clear();
        if (failure != null) throw failure;
    }

    /** Decodes a bounded snapshot of the current file bytes and checks the planned dimensions.
     * @param path source image file
     * @param planned preflight dimensions
     * @return independently decoded image
     * @throws IOException if dimensions change or the current file cannot be decoded
     */
    private static BufferedImage readImage(Path path, ExportLimits.Dimensions planned) throws IOException {
        int limit = ExportLimits.encodedInputLimit();
        if (Files.size(path) > limit) {
            throw new IllegalArgumentException("Encoded source byte limit exceeded: " + path);
        }
        byte[] bytes;
        try (var input = Files.newInputStream(path)) {
            bytes = input.readNBytes(limit + 1);
        }
        if (bytes.length > limit) {
            throw new IllegalArgumentException("Encoded source byte limit exceeded: " + path);
        }
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw new IOException("Unsupported image: " + path);
            var reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                var actualSize = new ExportLimits.Dimensions(reader.getWidth(0), reader.getHeight(0));
                ExportLimits.validateDimensions(actualSize, path);
                if (!actualSize.equals(planned)) throw new IOException("Source dimensions changed: " + path);
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        }
    }
    /**
     * Lists supported image files in filename order for deterministic media binding.
     * Each file supplies a single frame, including the first image of a GIF file.
     * @param folder directory containing a sequence of images
     * @return immutable ordered absolute paths
     * @throws IOException if the directory cannot be read or has fewer than two images
     */
    static List<Path> listImageSequencePaths(Path folder) throws IOException {
        return listImageSequencePaths(folder, true);
    }

    /** Lists image sequence entries, optionally rejecting symbolic links before reading file attributes.
     * @param folder directory containing a sequence of images
     * @param allowLinks true for explicit API paths; false for console selection
     * @return immutable ordered absolute frame paths
     * @throws IOException if the directory cannot be read or a frame is unsafe
     */
    static List<Path> listImageSequencePaths(Path folder, boolean allowLinks) throws IOException {
        List<Path> candidates;
        try (var files = Files.list(folder)) {
            candidates = files.filter(path -> {
                String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                return name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg")
                        || name.endsWith(".bmp") || name.endsWith(".gif");
            }).sorted().toList();
        }
        var paths = new ArrayList<Path>();
        for (Path candidate : candidates) {
            if (!allowLinks && Files.isSymbolicLink(candidate)) {
                throw new IOException("Symbolic links are not accepted in image sequences");
            }
            if (allowLinks ? Files.isRegularFile(candidate) : Files.isRegularFile(candidate, LinkOption.NOFOLLOW_LINKS)) {
                paths.add(candidate.toAbsolutePath().normalize());
            }
        }
        if (paths.size() < 2) throw new IOException("At least two image files are required");
        ExportLimits.checkFrames(paths.size());
        return List.copyOf(paths);
    }

    /**
     * Opens a still file or image-sequence directory for recipe preview. A still is
     * captured once; sequence dimensions are inspected before lazy decoding. Files backing a sequence
     * must remain unchanged during preparation and rendering; the loader does not track content changes.
     * @param path still image or directory of ordered frames
     * @param fps source frame rate, ignored for a still image
     * @return source provider with independent decoded frames
     * @throws IOException if source inspection or loading fails
     */
    static FrameSource openFrameSource(Path path, double fps) throws IOException {
        if (!Files.isDirectory(path)) {
            return FrameSource.fromStillImage(readImage(path, ExportLimits.inspect(path)));
        }
        List<Path> paths = listImageSequencePaths(path);
        return openImageSequenceSource(paths, fps);
    }

    /**
     * Binds a uniformly timed, same-sized image sequence to the in-memory media contract.
     * The image at index i starts at i/fps; the last frame is also the inclusive endpoint.
     * Every request decodes only the selected file and checks its dimensions. The provider
     * owns the ordered path list, not the files; callers must keep those files stable
     * during rendering. Returned images do not alias a reused decoding buffer.
     * @param paths ordered frame paths
     * @param fps finite positive source frame rate
     * @return seekable provider; frame-read failures are conveyed as UncheckedIOException
     * @throws IOException if source preflight fails
     */
    static FrameSource openImageSequenceSource(List<Path> paths, double fps) throws IOException {
        List<Path> framePaths = List.copyOf(paths);
        if (!Double.isFinite(fps) || fps <= 0) {
            throw new IllegalArgumentException("Moving source requires positive FPS");
        }
        ExportLimits.checkFrames(framePaths.size());
        double[] times = new double[framePaths.size()];
        for (int index = 0; index < times.length; index++) {
            times[index] = index / fps;
            if (!Double.isFinite(times[index]) || (index > 0 && times[index] <= times[index - 1])) {
                throw new IllegalArgumentException("Image sequence timestamps exceed representable precision");
            }
        }
        double duration = times[times.length - 1];
        return openTimedImageSequenceSource(framePaths, times, duration);
    }

    /** Opens preflighted, same-sized images with explicitly resolved presentation times.
     * @param paths ordered caller-owned or session-owned image paths
     * @param times monotonically ordered presentation times in seconds, owned by this provider
     * @param duration inclusive media endpoint
     * @return seekable provider decoding only the selected frame on each request
     * @throws IOException if a frame cannot be inspected
     */
    private static FrameSource openTimedImageSequenceSource(List<Path> paths, double[] times, double duration) throws IOException {
        List<Path> framePaths = List.copyOf(paths);
        var dimensions = ExportLimits.inspect(framePaths.getFirst());
        for (int index = 1; index < framePaths.size(); index++) {
            if (!dimensions.equals(ExportLimits.inspect(framePaths.get(index)))) {
                throw new IllegalArgumentException("Moving source frames must share dimensions");
            }
        }
        return new FrameSource() {
            /** @return fixed horizontal size of every frame */
            @Override public int width() { return dimensions.width(); }
            /** @return fixed vertical size of every frame */
            @Override public int height() { return dimensions.height(); }
            /** @return inclusive media endpoint in seconds */
            @Override public double durationSeconds() { return duration; }
            /**
             * Selects the most recent frame whose start time does not exceed the request.
             * Compare actual i/fps boundaries to avoid rounding an exact frame time down.
             * @param mediaTimeSeconds valid media timestamp
             * @return independently decoded frame of the declared size
             */
            @Override public BufferedImage frameAt(double mediaTimeSeconds) {
                if (!Double.isFinite(mediaTimeSeconds) || mediaTimeSeconds < 0 || mediaTimeSeconds > duration) {
                    throw new IllegalArgumentException("Image-sequence time outside source duration");
                }
                int low = 0;
                int high = framePaths.size() - 1;
                while (low < high) {
                    int middle = low + (high - low + 1) / 2;
                    if (times[middle] <= mediaTimeSeconds) low = middle;
                    else high = middle - 1;
                }
                try {
                    return readImage(framePaths.get(low), dimensions);
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            }
        };
    }
}
