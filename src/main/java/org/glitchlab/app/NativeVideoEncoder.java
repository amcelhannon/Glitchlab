package org.glitchlab.app;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.glitchlab.api.recipe.Recipe;

/** Encodes existing recipe PNGs and reconstructs the main source audio on the output clock. */
final class NativeVideoEncoder {
    /** Common output audio sample rate, in samples per second. */
    private static final int SAMPLE_RATE = 48_000;
    /** Bounds filter-graph complexity and avoids unbounded FFmpeg inputs. */
    private static final int MAX_AUDIO_SEGMENTS = 512;
    /** Stateless presentation encoder. */
    private NativeVideoEncoder() { }

    /** Checks native presentation requirements before any existing output is deleted.
     * @param recipe resolved source clock and pauses
     * @param fps requested native presentation rate
     * @param format requested container, or NONE for PNG-only export
     * @param audio native main-source metadata, or null
     * @return prepared audio filter text, or null for a silent or non-native export
     * @throws IOException if the required encoder or source audio cannot be inspected
     */
    static String prepareAudioGraph(Recipe recipe, double fps, VideoFormat format,
                                    MediaSources.NativeAudio audio) throws IOException {
        if (format == VideoFormat.NONE) return null;
        double duration = ExportLimits.calculateFrameCount(recipe.durationSeconds(), fps) / fps;
        if (!Double.isFinite(duration) || duration <= 0) {
            throw new IllegalArgumentException("Invalid native presentation duration");
        }
        int channels = audio == null ? 0 : readAudioChannels(audio.path());
        String filters = channels == 0 ? null : buildAudioGraph(recipe, audio.videoStartSeconds(), duration, channels);
        String encoders = FFmpegProcess.runCommand(List.of(FFmpegProcess.getFFmpegExecutable(),
                "-hide_banner", "-encoders"), FFmpegProcess.DIAGNOSTIC_LIMIT_BYTES);
        requireEncoder(encoders, format == VideoFormat.MKV ? "ffv1" : "libx264");
        if (channels > 0) requireEncoder(encoders, format == VideoFormat.MKV ? "pcm_s24le" : "aac");
        return filters;
    }

    /** Rejects an unavailable named encoder using FFmpeg's advertised encoder list.
     * @param encoders output of FFmpeg's encoder listing
     * @param name exact required encoder identifier
     * @throws IOException if the local FFmpeg build does not advertise that encoder
     */
    private static void requireEncoder(String encoders, String name) throws IOException {
        boolean available = encoders.lines().map(String::strip).map(line -> line.split("\\s+", 3))
                .anyMatch(fields -> fields.length >= 2 && fields[1].equals(name));
        if (!available) throw new IOException("Required FFmpeg encoder unavailable: " + name);
    }

    /** Encodes a native presentation without re-rendering the recipe.
     * @param folder directory containing numbered PNG frames
     * @param fps constant presentation rate
     * @param format native output container
     * @param audio original native source metadata, or null
     * @param filters preflighted audio filter graph, or null for no audio
     * @throws IOException if probing, encoding or temporary file cleanup fails
     */
    static void encode(Path folder, double fps, VideoFormat format,
                       MediaSources.NativeAudio audio, String filters) throws IOException {
        Path destination = folder.toAbsolutePath().normalize();
        var command = new ArrayList<>(List.of(FFmpegProcess.getFFmpegExecutable(), "-hide_banner", "-loglevel", "error",
                "-nostdin", "-n", "-framerate", Double.toString(fps), "-start_number", "0", "-i",
                destination.resolve("frame-%06d.png").toString()));
        Path graph = null;
        try {
            if (filters != null) {
                graph = Files.createTempFile("glitchlab-audio-", ".txt");
                Files.writeString(graph, filters);
                command.addAll(List.of("-copyts", "-protocol_whitelist", "file,pipe", "-i", audio.path().toString(),
                        "-filter_complex_script", graph.toString(), "-map", "0:v:0", "-map", "[audio]"));
                command.addAll(format == VideoFormat.MKV ? List.of("-c:a", "pcm_s24le") : List.of("-c:a", "aac", "-b:a", "256k"));
            } else command.addAll(List.of("-map", "0:v:0", "-an"));
            if (format == VideoFormat.MKV) {
                command.addAll(List.of("-c:v", "ffv1", "-pix_fmt", "bgra", destination.resolve("video.mkv").toString()));
            } else {
                // YUV 4:2:0 requires even dimensions; preserve the entire frame and pad at most one edge pixel.
                command.addAll(List.of("-vf", "pad=ceil(iw/2)*2:ceil(ih/2)*2", "-c:v", "libx264", "-pix_fmt", "yuv420p",
                        "-crf", "18", "-movflags", "+faststart", destination.resolve("video.mp4").toString()));
            }
            FFmpegProcess.runCommand(command, FFmpegProcess.DIAGNOSTIC_LIMIT_BYTES);
        } finally {
            if (graph != null) Files.deleteIfExists(graph);
        }
    }

    /** Reads the first audio stream channel count without decoding it.
     * @param path original native container
     * @return channel count, or zero if no audio stream exists
     * @throws IOException if media inspection fails
     */
    private static int readAudioChannels(Path path) throws IOException {
        String result = FFmpegProcess.runCommand(List.of(FFmpegProcess.getFFprobeExecutable(), "-v", "error",
                "-protocol_whitelist", "file,pipe", "-select_streams", "a:0", "-show_entries", "stream=channels",
                "-of", "csv=p=0", path.toString()), FFmpegProcess.DIAGNOSTIC_LIMIT_BYTES).strip();
        if (result.isEmpty()) return 0;
        try {
            int channels = Integer.parseInt(result);
            if (channels < 1 || channels > 8) throw new NumberFormatException("Unsupported channel count");
            return channels;
        } catch (NumberFormatException invalid) { throw new IOException("Unsupported source audio channel count: " + result, invalid); }
    }

    /** Creates a graph on an integer sample clock to avoid accumulated rounding errors.
     * First align audio PTS to the first video frame, fill gaps and pad a short track.
     * Split into source-playing intervals; insert explicit silence for every output pause.
     * The extra CFR presentation tail holds the final video sample and is silent.
     * @param recipe source pause schedule
     * @param videoStart absolute first-video timestamp in seconds
     * @param presentationDuration duration of the encoded CFR sequence
     * @param channels source channel count
     * @return FFmpeg filter graph with output label audio
     */
    static String buildAudioGraph(Recipe recipe, double videoStart, double presentationDuration, int channels) {
        if (!Double.isFinite(videoStart)) throw new IllegalArgumentException("Invalid audio clock origin");
        String layout = channels + "c";
        var segments = new ArrayList<AudioSegment>();
        long previous = 0;
        long source = 0;
        for (var pause : recipe.sourcePauses()) {
            long start = sampleAt(pause.startSeconds());
            long end = sampleAt(pause.endSeconds());
            if (start > previous) {
                segments.add(new AudioSegment(source, start - previous, false));
                source += start - previous;
            }
            if (end > start) segments.add(new AudioSegment(0, end - start, true));
            previous = end;
        }
        long end = sampleAt(recipe.durationSeconds());
        if (end > previous) segments.add(new AudioSegment(source, end - previous, false));
        long tail = sampleAt(presentationDuration) - end;
        if (tail > 0) segments.add(new AudioSegment(0, tail, true));
        if (segments.isEmpty() || segments.size() > MAX_AUDIO_SEGMENTS) {
            throw new IllegalArgumentException("Unsupported audio schedule segment count");
        }
        long playing = segments.stream().filter(segment -> !segment.silent()).count();
        var graph = new StringBuilder();
        if (playing > 0) {
            graph.append("[1:a:0]asetpts=PTS-(").append(videoStart).append(")/TB,aresample=").append(SAMPLE_RATE)
                    .append(":async=1:first_pts=0,aformat=sample_fmts=fltp:channel_layouts=").append(layout).append(",apad,atrim=end_sample=")
                    .append(segments.stream().filter(segment -> !segment.silent()).mapToLong(AudioSegment::length).sum());
            if (playing > 1) graph.append(",asplit=").append(playing);
            for (int i = 0; i < playing; i++) graph.append("[src").append(i).append(']');
            graph.append(';');
        }
        int nextSource = 0;
        for (int i = 0; i < segments.size(); i++) {
            AudioSegment segment = segments.get(i);
            if (segment.silent()) graph.append("anullsrc=r=").append(SAMPLE_RATE).append(":cl=").append(layout).append(",atrim=end_sample=").append(segment.length());
            else graph.append("[src").append(nextSource++).append("]atrim=start_sample=").append(segment.sourceStart())
                    .append(":end_sample=").append(segment.sourceStart() + segment.length());
            graph.append(",asetpts=N/SR/TB[a").append(i).append("];");
        }
        for (int i = 0; i < segments.size(); i++) graph.append("[a").append(i).append(']');
        return graph.append("concat=n=").append(segments.size()).append(":v=0:a=1[audio]").toString();
    }

    /** Rounds an absolute time to the nearest output audio sample.
     * @param seconds nonnegative output time
     * @return sample boundary
     */
    private static long sampleAt(double seconds) {
        if (!Double.isFinite(seconds) || seconds < 0 || seconds >= Long.MAX_VALUE / (double) SAMPLE_RATE) {
            throw new IllegalArgumentException("Audio duration exceeds sample clock capacity");
        }
        return Math.round(seconds * SAMPLE_RATE);
    }

    /** One contiguous output interval.
     * @param sourceStart first aligned source sample (unused for silence)
     * @param length number of output samples
     * @param silent whether to generate silence instead of reading the source
     */
    private record AudioSegment(long sourceStart, long length, boolean silent) { }
}
