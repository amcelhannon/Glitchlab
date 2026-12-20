package org.glitchlab.app;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import javax.imageio.ImageIO;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.generation.*;
import org.glitchlab.api.morph.VoronoiMorphEffect;
import org.glitchlab.api.morph.VoronoiMorphParameters;
import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.RecipeJsonCodec;
import org.glitchlab.api.recipe.RecipeRenderer;
import org.glitchlab.api.stack.EffectStack;
import org.glitchlab.api.stack.EffectStackEntry;

/** Real FFmpeg integration checks, separate from the FFmpeg-independent foundation suite. */
public final class NativeVideoCheck {
    /** Number of successful assertions recorded during this verification. */
    private static int assertions;

    /** Prevents construction of this stateless integration test. */
    private NativeVideoCheck() { }

    /** Creates its own synthetic, lossless media, verifies the complete application path, and cleans up.
     * @param args unused command-line arguments
     * @throws IOException if media or temporary files cannot be created
     */
    public static void main(String[] args) throws IOException {
        assertions = 0;
        Path workspace = Files.createTempDirectory("glitch-native-video-");
        try {
            Path input = Files.createDirectory(workspace.resolve("input frames"));
            var frames = new ArrayList<BufferedImage>();
            for (int index = 0; index < 5; index++) {
                var image = createImage(37, 23, index + 90);
                frames.add(image);
                RecipeExporter.writeImage(image, input.resolve(RecipeExporter.formatFrameFilename(index)));
            }
            Path video = workspace.resolve("native source.mkv");
            encodeFixture(input, video);
            Path target = workspace.resolve("target.png");
            RecipeExporter.writeImage(createImage(23, 37, 17), target);
            try (var media = new MediaSources()) {
                var provider = media.openMediaSource(video, 0);
                require(provider.width() == 37 && provider.height() == 23, "native source dimensions");
                require(Math.abs(provider.durationSeconds() - 1) < 1e-12, "native clip duration");
                for (int index = 4; index >= 0; index--) {
                    same(frames.get(index), provider.frameAt(index / 5.0), "native timestamp boundary");
                    if (index > 0) same(frames.get(index - 1), provider.frameAt(Math.nextDown(index / 5.0)), "native fractional seek");
                }
                same(frames.getLast(), provider.frameAt(provider.durationSeconds()), "inclusive endpoint");
                provider.frameAt(0).setRGB(0, 0, 0);
                same(frames.getFirst(), provider.frameAt(0), "decoded frame ownership");
                var entries = new ArrayList<EffectStackEntry<?>>();
                for (var policy : EffectParameterPolicies.getAllParameterPolicies()) {
                    if (!policy.getDefinition().requiresPreparation()) entries.add(createOccurrence(policy));
                }
                var settings = new VoronoiMorphParameters(48, VoronoiMorphParameters.Fit.CENTER_CROP,
                        VoronoiMorphParameters.Strategy.HYBRID, 0, 0, 1, 1.5, .6);
                var morph = EffectParameterPolicies.VORONOI_MORPH;
                var fixed = new VoronoiMorphEffect.MorphConfiguration(settings, "target still", 0, .2,
                        VoronoiMorphEffect.ContentMode.FIXED_IMAGE);
                var live = new VoronoiMorphEffect.MorphConfiguration(settings, "target video", .4, .5,
                        VoronoiMorphEffect.ContentMode.LIVE_MAPPING);
                entries.add(new EffectStackEntry<>(14, 0, morph.createConstantTrajectory(new VoronoiMorphEffect.Parameters(fixed, .5)), EffectRegion.FULL_IMAGE, .2, ActivationCurve.FULL_ACTIVATION));
                entries.add(new EffectStackEntry<>(15, 0, morph.createConstantTrajectory(new VoronoiMorphEffect.Parameters(live, .75)), EffectRegion.FULL_IMAGE, .5, ActivationCurve.FULL_ACTIVATION));
                var recipe = new Recipe("main video", new EffectStack(entries), 1.2, List.of(new Recipe.SourcePause(.2, .4)));
                var paths = Map.of("main video", video, "target still", target, "target video", video);
                var sources = Map.of("main video", provider, "target still", media.openMediaSource(target, 0), "target video", provider);
                var prepared = RecipeRenderer.prepareRecipe(recipe, sources);
                Path output = Main.exportAnimation(recipe, paths, Map.of(), 5, false, VideoFormat.MKV, workspace.resolve("render output"), false);
                require(recipe.equals(RecipeJsonCodec.decodeRecipe(Files.readString(output.resolve("recipe.json")))), "native recipe saved");
                try (var decoded = new MediaSources()) {
                    var renderedVideo = decoded.openMediaSource(output.resolve("video.mkv"), 0);
                    for (int frame = 0; frame < 7; frame++) {
                        double time = frame == 6 ? recipe.durationSeconds() : frame / 5.0;
                        BufferedImage expected = prepared.renderFrameAtTime(time);
                        BufferedImage png = ImageIO.read(output.resolve(RecipeExporter.formatFrameFilename(frame)).toFile());
                        same(expected, png, "native output uses recipe pixels");
                        same(png, renderedVideo.frameAt(frame / 5.0), "FFV1 BGRA pixel parity");
                    }
                }
                Path still = Main.exportStillFrame(recipe, paths, Map.of(), .75, workspace.resolve("still output"), false);
                same(prepared.renderFrameAtTime(.75), ImageIO.read(still.resolve(RecipeExporter.formatFrameFilename(0)).toFile()), "native source still-time path");
            }
            // Exercise the interactive route with a native source and native output, not only public methods.
            Path interactive = workspace.resolve("interactive");
            String script = String.join("\n", "4", "1", ".8", "1", "4", "1", "23", "1", "5",
                    video.toString(), "5", "n", "n", "");
            String console = CLITestWorkspace.runApplication(interactive, script);
            require(Files.isRegularFile(interactive.resolve("video.mkv")) && !console.contains("Error:"), "interactive native output");
            verifyVariableFrameSpacing(workspace, input, frames);
            verifyAudioAndMP4(workspace, video);
            verifyOffsetStereoWithMultiplePauses(workspace, video);
            verifyRelativeAudioStarts(workspace, video);
            verifySubprocessInterruption();
            verifySubprocessFailures();
            verifyMissingEncoderPreflight(workspace, target);
        } finally {
            try (var paths = Files.walk(workspace)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("NativeVideoCheck: " + assertions + " assertions passed");
    }

    /** Verifies actual audio samples around a pause and checks odd-sized MP4 output.
     * @param workspace isolated fixture directory
     * @param video lossless silent source clip
     * @throws IOException if encoding or inspection fails
     */
    private static void verifyAudioAndMP4(Path workspace, Path video) throws IOException {
        Path source = workspace.resolve("audio-source.mkv");
        // Distinct tones before and after 0.2 s expose a source-clock jump or premature resume.
        FFmpegProcess.runCommand(List.of(FFmpegProcess.getFFmpegExecutable(), "-v", "error", "-nostdin",
                "-i", video.toString(), "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=48000:duration=0.2",
                "-f", "lavfi", "-i", "sine=frequency=880:sample_rate=48000:duration=0.8",
                "-filter_complex", "[1:a][2:a]concat=n=2:v=0:a=1[a]", "-map", "0:v", "-map", "[a]",
                "-c:v", "copy", "-c:a", "pcm_s16le", source.toString()), FFmpegProcess.DIAGNOSTIC_LIMIT_BYTES);
        Recipe recipe = new Recipe("source", new EffectStack(), 1.2, List.of(new Recipe.SourcePause(.2, .4)));
        for (VideoFormat format : List.of(VideoFormat.MKV, VideoFormat.MP4)) {
            Path output = Main.exportAnimation(recipe, Map.of("source", source), Map.of(), 5, false, format,
                    workspace.resolve(format.name()), false);
            Path encoded = output.resolve(format == VideoFormat.MKV ? "video.mkv" : "video.mp4");
            require(Files.isRegularFile(encoded), format + " encoded");
            Path samples = workspace.resolve(format.name() + ".pcm");
            FFmpegProcess.runCommand(List.of(FFmpegProcess.getFFmpegExecutable(), "-v", "error", "-nostdin", "-i", encoded.toString(),
                    "-map", "0:a:0", "-ac", "1", "-ar", "48000", "-f", "s16le", samples.toString()), FFmpegProcess.DIAGNOSTIC_LIMIT_BYTES);
            var data = java.nio.ByteBuffer.wrap(Files.readAllBytes(samples)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            require(data.remaining() >= 1.39 * 48000 * 2, format + " audio covers CFR presentation");
            require(rms(data, .06, .15) > 1000, format + " source audio before pause");
            require(rms(data, .26, .34) < 100, format + " pause silence");
            require(rms(data, .48, .57) > 1000, format + " audio resumes");
            require(zeroCrossings(data, .06, .15) < 55 && zeroCrossings(data, .48, .57) > 65, format + " resumed correct tone");
            require(rms(data, 1.27, 1.34) < 100, format + " silent presentation tail");
            try (var media = new MediaSources()) {
                var rendered = media.openMediaSource(encoded, 0);
                require(rendered.width() == (format == VideoFormat.MKV ? 37 : 38)
                        && rendered.height() == (format == VideoFormat.MKV ? 23 : 24), format + " odd dimensions");
            }
        }
    }

    /** Tests an offset media clock and two independent stereo tones across two pauses.
     * @param workspace isolated fixture directory
     * @param video silent one-second source video
     * @throws IOException if encoding or inspection fails
     */
    private static void verifyOffsetStereoWithMultiplePauses(Path workspace, Path video) throws IOException {
        Path source = workspace.resolve("offset-stereo.mkv");
        FFmpegProcess.runCommand(List.of(FFmpegProcess.getFFmpegExecutable(), "-v", "error", "-nostdin",
                "-i", video.toString(), "-f", "lavfi", "-i",
                "aevalsrc=0.2*sin(2*PI*(440+440*gte(t\\,0.4))*t)|0.2*sin(2*PI*220*t):s=48000:d=1:c=stereo",
                "-map", "0:v", "-map", "1:a", "-c:v", "copy", "-c:a", "pcm_s16le", "-output_ts_offset", "3", source.toString()),
                FFmpegProcess.DIAGNOSTIC_LIMIT_BYTES);
        try (var media = new MediaSources()) {
            var provider = media.openMediaSource(source, 0);
            require(Math.abs(media.getNativeAudio(provider).videoStartSeconds() - 3) < 1e-9, "nonzero video PTS fixture");
        }
        Recipe recipe = new Recipe("source", new EffectStack(), 1.4,
                List.of(new Recipe.SourcePause(.2, .4), new Recipe.SourcePause(.6, .8)));
        for (VideoFormat format : List.of(VideoFormat.MKV, VideoFormat.MP4)) {
            Path output = Main.exportAnimation(recipe, Map.of("source", source), Map.of(), 10, false, format,
                    workspace.resolve("offset-" + format), false);
            Path encoded = output.resolve(format == VideoFormat.MKV ? "video.mkv" : "video.mp4");
            String channels = FFmpegProcess.runCommand(List.of(FFmpegProcess.getFFprobeExecutable(), "-v", "error", "-select_streams", "a:0",
                    "-show_entries", "stream=channels", "-of", "csv=p=0", encoded.toString()), 1024).strip();
            require(channels.equals("2"), format + " preserves stereo channel count");
            for (int channel = 0; channel < 2; channel++) {
                Path samples = workspace.resolve("offset-" + format + "-" + channel + ".pcm");
                FFmpegProcess.runCommand(List.of(FFmpegProcess.getFFmpegExecutable(), "-v", "error", "-nostdin", "-i", encoded.toString(),
                        "-map", "0:a:0", "-af", "pan=mono|c0=c" + channel, "-ar", "48000", "-f", "s16le", samples.toString()),
                        FFmpegProcess.DIAGNOSTIC_LIMIT_BYTES);
                var data = java.nio.ByteBuffer.wrap(Files.readAllBytes(samples)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                require(rms(data, .06, .15) > 1000 && rms(data, .46, .55) > 1000 && rms(data, .86, .95) > 1000,
                        format + " channel " + channel + " plays in all three intervals");
                require(rms(data, .26, .34) < 100 && rms(data, .66, .74) < 100,
                        format + " channel " + channel + " silent during both pauses");
                int before = zeroCrossings(data, .06, .15), after = zeroCrossings(data, .86, .95);
                require(channel == 0 ? before > 30 && before < 50 && after > 65 && after < 90
                        : before > 15 && before < 25 && after > 15 && after < 25,
                        format + " preserves channel identity and source-clock position");
            }
        }
    }

    /** Verifies relative audio/video origins and six distinct channels, including pause alignment.
     * @param workspace isolated fixture directory
     * @param video one-second silent source video
     * @throws IOException if creation, export or inspection fails
     */
    private static void verifyRelativeAudioStarts(Path workspace, Path video) throws IOException {
        for (boolean audioLate : new boolean[]{false, true}) {
            String id = audioLate ? "late" : "early";
            Path source = workspace.resolve(id + "-surround.mkv");
            String signal = "aevalsrc=0.15*sin(2*PI*200*t)|0.15*sin(2*PI*300*t)|0.15*sin(2*PI*400*t)"
                    + "|0.15*sin(2*PI*60*t)|0.15*sin(2*PI*500*t)|0.15*sin(2*PI*600*t):s=48000:d=1:c=5.1";
            FFmpegProcess.runCommand(List.of(FFmpegProcess.getFFmpegExecutable(), "-v", "error", "-nostdin",
                    "-itsoffset", audioLate ? "0" : "0.2", "-i", video.toString(),
                    "-itsoffset", audioLate ? "0.2" : "0", "-f", "lavfi", "-i", signal,
                    "-map", "0:v", "-map", "1:a", "-c:v", "copy", "-c:a", "pcm_s16le", "-output_ts_offset", "3", source.toString()),
                    FFmpegProcess.DIAGNOSTIC_LIMIT_BYTES);
            Recipe recipe = new Recipe("source", new EffectStack(), 1.4,
                    List.of(new Recipe.SourcePause(.1, .3), new Recipe.SourcePause(.6, .8)));
            for (VideoFormat format : List.of(VideoFormat.MKV, VideoFormat.MP4)) {
                Path output = Main.exportAnimation(recipe, Map.of("source", source), Map.of(), 10, false, format,
                        workspace.resolve(id + "-" + format), false);
                Path encoded = output.resolve(format == VideoFormat.MKV ? "video.mkv" : "video.mp4");
                String channels = FFmpegProcess.runCommand(List.of(FFmpegProcess.getFFprobeExecutable(), "-v", "error",
                        "-select_streams", "a:0", "-show_entries", "stream=channels", "-of", "csv=p=0", encoded.toString()), 1024).strip();
                require(channels.equals("6"), id + " " + format + " six output channels");
                int[] frequencies = {200, 300, 400, 60, 500, 600};
                for (int channel = 0; channel < frequencies.length; channel++) {
                    Path samples = workspace.resolve(id + "-" + format + "-" + channel + ".pcm");
                    FFmpegProcess.runCommand(List.of(FFmpegProcess.getFFmpegExecutable(), "-v", "error", "-nostdin", "-i", encoded.toString(),
                            "-map", "0:a:0", "-af", "pan=mono|c0=c" + channel, "-ar", "48000", "-f", "s16le", samples.toString()),
                            FFmpegProcess.DIAGNOSTIC_LIMIT_BYTES);
                    var data = java.nio.ByteBuffer.wrap(Files.readAllBytes(samples)).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                    require(rms(data, .035, .075) < 150 == audioLate, id + " initial gap or leading audio removed");
                    require(rms(data, .15, .25) < 150 && rms(data, .67, .75) < 150, id + " pause silence channel " + channel);
                    require(rms(data, .46, .54) > 500 && rms(data, .86, .94) > 500, id + " resumed audio channel " + channel);
                    int count = zeroCrossings(data, .86, .94);
                    require(Math.abs(count - .08 * frequencies[channel]) <= 3, id + " channel identity " + channel + " " + format);
                    if (!audioLate) require(rms(data, 1.27, 1.34) < 150, id + " short-track tail padding");
                }
            }
        }
    }

    /** Measures root mean square amplitude over the interior of an audio interval.
     * @param data decoded mono signed 16-bit samples
     * @param start start time in seconds
     * @param end end time in seconds
     * @return RMS amplitude in signed 16-bit sample units
     */
    private static double rms(java.nio.ByteBuffer data, double start, double end) {
        int first = (int) Math.round(start * 48000), last = (int) Math.round(end * 48000);
        double sum = 0;
        for (int i = first; i < last; i++) { double value = data.getShort(2 * i); sum += value * value; }
        return Math.sqrt(sum / (last - first));
    }

    /** Counts positive zero crossings as a simple frequency discriminator.
     * @param data decoded mono samples
     * @param start start time in seconds
     * @param end end time in seconds
     * @return number of upward crossings
     */
    private static int zeroCrossings(java.nio.ByteBuffer data, double start, double end) {
        int count = 0;
        for (int i = (int) Math.round(start * 48000) + 1; i < Math.round(end * 48000); i++) {
            if (data.getShort(2 * (i - 1)) <= 0 && data.getShort(2 * i) > 0) count++;
        }
        return count;
    }

    /** Interrupts a real continuously running FFmpeg process while its output is silent.
     * @throws IOException if the worker fails to terminate
     */
    private static void verifySubprocessInterruption() throws IOException {
        var failure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        var worker = new Thread(() -> {
            try {
                FFmpegProcess.runCommand(List.of(FFmpegProcess.getFFmpegExecutable(), "-v", "error", "-nostdin", "-re",
                        "-f", "lavfi", "-i", "anullsrc", "-f", "null", "-"), 1024);
                failure.set(new AssertionError("Expected interruption"));
            } catch (IOException expected) {
                if (!Thread.currentThread().isInterrupted()) failure.set(new AssertionError("Lost interrupt status", expected));
            }
        });
        worker.setDaemon(true);
        worker.start();
        try { Thread.sleep(300); worker.interrupt(); worker.join(5000); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new IOException(interrupted); }
        require(!worker.isAlive() && failure.get() == null, "silent subprocess interruption: " + failure.get());
    }

    /** Checks diagnostic overflow, unsuccessful exit and a deadline on a silent process.
     * @throws IOException if FFmpeg cannot be invoked or reports an unexpected failure
     */
    private static void verifySubprocessFailures() throws IOException {
        String ffmpeg = FFmpegProcess.getFFmpegExecutable();
        try {
            FFmpegProcess.runCommand(List.of(ffmpeg, "-version"), 1);
            throw new AssertionError("Expected diagnostic limit failure");
        } catch (IOException expected) {
            require(expected.getMessage().contains("output limit"), "diagnostic output bounded");
        }
        try {
            FFmpegProcess.runCommand(List.of(ffmpeg, "-hide_banner", "-definitely_invalid_glitchlab_option"), FFmpegProcess.DIAGNOSTIC_LIMIT_BYTES);
            throw new AssertionError("Expected nonzero exit");
        } catch (IOException expected) {
            require(expected.getMessage().contains("failed ("), "nonzero exit detected");
        }
        String key = "glitchlab.mediaTimeoutSeconds";
        String prior = System.getProperty(key);
        try {
            System.setProperty(key, "1");
            try {
                FFmpegProcess.runCommand(List.of(ffmpeg, "-v", "error", "-nostdin", "-re",
                        "-f", "lavfi", "-i", "anullsrc", "-f", "null", "-"), 1024);
                throw new AssertionError("Expected deadline");
            } catch (IOException expected) {
                require(expected.getMessage().contains("timed out"), "silent command deadline detected");
            }
        } finally {
            if (prior == null) System.clearProperty(key); else System.setProperty(key, prior);
        }
    }

    /** Checks that native presentation prerequisites are validated before output replacement.
     * @param workspace isolated fixture directory
     * @param still existing PNG source
     * @throws IOException if the sentinel cannot be created or inspected
     */
    private static void verifyMissingEncoderPreflight(Path workspace, Path still) throws IOException {
        Path destination = Files.createDirectory(workspace.resolve("encoder-preflight"));
        Path sentinel = Files.writeString(destination.resolve("prior.txt"), "preserve");
        String key = "glitchlab.ffmpeg";
        String prior = System.getProperty(key);
        try {
            System.setProperty(key, workspace.resolve("missing-ffmpeg-executable").toString());
            try {
                Main.exportAnimation(new Recipe("source", new EffectStack(), 1, List.of()), Map.of("source", still),
                        Map.of(), 5, false, VideoFormat.MKV, destination, true);
                throw new AssertionError("Expected missing executable failure");
            } catch (IOException expected) {
                require(Files.readString(sentinel).equals("preserve"), "missing encoder did not erase prior output");
            }
        } finally {
            if (prior == null) System.clearProperty(key); else System.setProperty(key, prior);
        }
    }

    /** Creates an ordinary preferred occurrence using the authoritative policy.
     * @param policy built-in ordinary effect policy
     * @param <P> concrete parameter type
     * @return typed occurrence with a deterministic renderer seed
     */
    private static <P> EffectStackEntry<P> createOccurrence(EffectParameterPolicy<P> policy) {
        return new EffectStackEntry<>(13, 0, policy.createConstantTrajectory(policy.getDefinition().createPreferredParameters()), EffectRegion.FULL_IMAGE);
    }

    /** Creates a lossless native video from the synthetic PNG fixture.
     * @param folder numbered source frames
     * @param video requested fixture path
     * @throws IOException if FFmpeg fails
     */
    private static void encodeFixture(Path folder, Path video) throws IOException {
        FFmpegProcess.runCommand(List.of(FFmpegProcess.getFFmpegExecutable(), "-hide_banner", "-loglevel", "error",
                "-nostdin", "-framerate", "5", "-start_number", "0", "-i", folder.resolve("frame-%06d.png").toString(),
                "-c:v", "ffv1", "-pix_fmt", "bgra", video.toString()), FFmpegProcess.DIAGNOSTIC_LIMIT_BYTES);
    }

    /** Creates a variable-frame-rate fixture using unequal FFmpeg concat durations.
     * @param workspace isolated directory for the fixture
     * @param input synthetic numbered PNGs
     * @param frames independent reference images
     * @throws IOException if media cannot be written or decoded
     */
    private static void verifyVariableFrameSpacing(Path workspace, Path input, List<BufferedImage> frames) throws IOException {
        Path list = workspace.resolve("variable.ffconcat");
        Files.writeString(list, "ffconcat version 1.0\nfile 'input frames/frame-000000.png'\nduration 0.12\n"
                + "file 'input frames/frame-000001.png'\nduration 0.28\nfile 'input frames/frame-000002.png'\n");
        Path video = workspace.resolve("variable.mkv");
        FFmpegProcess.runCommand(List.of(FFmpegProcess.getFFmpegExecutable(), "-hide_banner", "-loglevel", "error",
                "-nostdin", "-f", "concat", "-safe", "0", "-i", list.toString(), "-fps_mode", "passthrough",
                "-c:v", "ffv1", "-pix_fmt", "bgra", video.toString()), FFmpegProcess.DIAGNOSTIC_LIMIT_BYTES);
        try (var media = new MediaSources()) {
            var provider = media.openMediaSource(video, 0);
            same(frames.get(0), provider.frameAt(.1), "variable first interval");
            same(frames.get(1), provider.frameAt(.13), "variable second interval");
            same(frames.get(1), provider.frameAt(.39), "variable second interval end");
            same(frames.get(2), provider.frameAt(.41), "variable third interval");
        }
    }

    /** Generates deterministic ARGB source pixels, including variable opacity.
     * @param width fixture width
     * @param height fixture height
     * @param seed pattern seed
     * @return independent image
     */
    private static BufferedImage createImage(int width, int height, int seed) {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        var random = new Random(seed);
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) image.setRGB(x, y, random.nextInt());
        return image;
    }

    /** Compares every original ARGB pixel, including alpha.
     * @param expected reference frame
     * @param actual decoded or rendered frame
     * @param message test context
     */
    private static void same(BufferedImage expected, BufferedImage actual, String message) {
        require(expected.getWidth() == actual.getWidth() && expected.getHeight() == actual.getHeight()
                && Arrays.equals(expected.getRGB(0, 0, expected.getWidth(), expected.getHeight(), null, 0, expected.getWidth()),
                        actual.getRGB(0, 0, actual.getWidth(), actual.getHeight(), null, 0, actual.getWidth())), message);
    }

    /** Records a required test condition.
     * @param condition assertion result
     * @param message diagnostic label
     */
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        assertions++;
    }
}
