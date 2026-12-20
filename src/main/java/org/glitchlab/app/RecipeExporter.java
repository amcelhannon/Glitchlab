package org.glitchlab.app;

import org.glitchlab.api.EffectPipeline;
import org.glitchlab.api.stack.EffectStepFactory;
import org.glitchlab.api.recipe.FrameSource;
import org.glitchlab.api.recipe.PreparedRecipe;
import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.RecipeJsonCodec;
import org.glitchlab.api.recipe.RecipeRenderer;
import org.glitchlab.internal.ImageSupport;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriter;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.IIOImage;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.FileImageOutputStream;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.Locale;
import java.util.Map;

/** Prepares and renders resolved recipes or independent artistic sweeps, then writes
 * the media and its JSON recipe. Does not select effects, read console input or manage
 * replacement consent; normal rendering uses the shared recipe runtime.
 */
final class RecipeExporter {
    /** Prevents instantiation of the stateless export boundary. */
    private RecipeExporter() { }

    /**
     * Renders a recipe with arbitrary logical media bindings. The recipe duration and
     * FPS determine the schedule, including its exact final endpoint. No effect-specific
     * dispatch, independent frame count, or extra export metadata is involved.
     * @param recipe resolved configuration
     * @param sources media providers keyed by logical identifiers
     * @param fps output sample rate
     * @param gif whether to include a GIF presentation
     * @param folder chosen output directory
     * @return output directory containing the recipe and rendered media
     * @throws IOException if reading or writing fails
     */
    static Path exportRecipe(Recipe recipe, Map<String, FrameSource> sources,
                             double fps, boolean gif, Path folder) throws IOException {
        int frames = ExportLimits.calculateFrameCount(recipe.durationSeconds(), fps);
        return exportRecipeFrames(recipe, sources, frames, recipe.durationSeconds(), fps, gif, folder);
    }

    /**
     * Renders the common PNG schedule once and encodes optional native presentation media.
     * @param recipe resolved configuration
     * @param sources logical source providers
     * @param fps requested presentation rate
     * @param gif whether to include a GIF presentation
     * @param format requested native video format
     * @param audio original main-source container metadata, or null
     * @param audioGraph preflighted audio graph, or null for a silent or non-native export
     * @param folder chosen output directory
     * @return destination containing recipe and media
     * @throws IOException if rendering, writing or encoding fails
     */
    static Path exportRecipe(Recipe recipe, Map<String, FrameSource> sources,
                             double fps, boolean gif, VideoFormat format, MediaSources.NativeAudio audio,
                             String audioGraph, Path folder) throws IOException {
        Path result = exportRecipe(recipe, sources, fps, gif, folder);
        if (format != VideoFormat.NONE) NativeVideoEncoder.encode(result, fps, format, audio, audioGraph);
        return result;
    }

    /**
     * Exports one frame at an explicitly chosen recipe time. The saved recipe retains
     * its complete original duration, effects and schedule, not a truncated configuration.
     * @param recipe resolved configuration
     * @param sources logical media bindings
     * @param time output timestamp in the recipe
     * @param folder chosen output directory
     * @return output directory containing the recipe and single frame
     * @throws IOException if reading or writing fails
     */
    static Path exportStillFrame(Recipe recipe, Map<String, FrameSource> sources,
                                double time, Path folder) throws IOException {
        recipe.calculateSourceTimeAtOutputTime(time);
        return exportRecipeFrames(recipe, sources, 1, time, 1, false, folder);
    }

    /**
     * Prepares the ordered stack once and writes either a still or the complete schedule.
     * The final sample is explicit because the last interval may be shorter than 1/FPS.
     * Source panels are copied under the provider monitor, just as the runtime snapshots
     * borrowed frames. No source path or effect type is needed at this boundary.
     * @param recipe resolved configuration
     * @param sources logical media bindings
     * @param frames derived normal frame count, or one for a still
     * @param finalTime exact last sample timestamp (also the timestamp of a still)
     * @param fps requested presentation rate
     * @param gif whether to write a GIF
     * @param folder chosen output directory
     * @return output directory
     * @throws IOException if media access or writing fails
     */
    private static Path exportRecipeFrames(Recipe recipe, Map<String, FrameSource> sources,
            int frames, double finalTime, double fps, boolean gif, Path folder) throws IOException {
        validateRecipeExport(recipe, sources, frames, finalTime, fps, gif);
        Map<String, FrameSource> sourceProviders = Map.copyOf(sources);
        FrameSource mainSource = sourceProviders.get(recipe.sourceId());
        boolean moving = mainSource.durationSeconds() > 0 && frames > 1;
        try {
            PreparedRecipe prepared = RecipeRenderer.prepareRecipe(recipe, sourceProviders);
            Files.createDirectories(folder);
            Files.writeString(folder.resolve("recipe.json"), RecipeJsonCodec.encodeRecipe(recipe));
            double firstTime = frames == 1 ? finalTime : 0;
            BufferedImage original = captureSourceImage(recipe, mainSource, firstTime);
            writeImage(original, folder.resolve("original.png"));
            var grid = new ComparisonGrid();
            grid.add("Original", original);
            var originals = new ComparisonGrid();
            try (var sequence = gif ? new GifSequence(folder.resolve("preview.gif"), fps) : null) {
                for (int frame = 0; frame < frames; frame++) {
                    double time = frame == frames - 1 ? finalTime : frame / fps;
                    BufferedImage result = prepared.renderFrameAtTime(time);
                    writeFrame(result, folder, frame, sequence);
                    if (ComparisonGrid.shouldIncludeFrame(frame, frames)) {
                        grid.add(String.format(Locale.ROOT, "Frame %d | %.3f s", frame, time), result);
                        if (moving) originals.add("Source " + frame, captureSourceImage(recipe, mainSource, time));
                    }
                }
            }
            grid.write(folder.resolve("comparison.png"));
            if (moving) originals.write(folder.resolve("source-comparison.png"));
            return folder;
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        }
    }

    /** Validates presentation and source metadata without allocating a prepared renderer.
     * @param recipe resolved configuration
     * @param sources logical media bindings
     * @param frames number of output samples
     * @param finalTime last requested output time
     * @param fps presentation rate
     * @param gif whether GIF constraints apply
     */
    static void validateRecipeExport(Recipe recipe, Map<String, FrameSource> sources,
            int frames, double finalTime, double fps, boolean gif) {
        validatePresentation(frames, fps, gif);
        ComparisonGrid.validatePanelCount(1L + Math.min(frames, ComparisonGrid.MAX_FRAME_PANELS));
        recipe.calculateSourceTimeAtOutputTime(finalTime);
        RecipeRenderer.validateRecipe(recipe, sources);
        FrameSource source = sources.get(recipe.sourceId());
        long originalReads = source.durationSeconds() > 0 && frames > 1 ? 1L + Math.min(frames, ComparisonGrid.MAX_FRAME_PANELS) : 1L;
        ExportLimits.addPixels(0, (long) source.width() * source.height(), frames + originalReads);
    }

    /**
     * Captures the unprocessed main source at the recipe's corresponding media time.
     * The copy is made while holding the provider's monitor because a custom source
     * may return the same mutable buffer on every request.
     * @param recipe configuration defining the source clock
     * @param source main source provider
     * @param outputTime requested output time
     * @return independently owned unprocessed image
     */
    private static BufferedImage captureSourceImage(Recipe recipe, FrameSource source, double outputTime) {
        double mediaTime = source.durationSeconds() == 0 ? 0 : recipe.calculateSourceTimeAtOutputTime(outputTime);
        synchronized (source) {
            return ImageSupport.createARGBCopy(source.frameAt(mediaTime));
        }
    }

    /**
     * Exports an independent artistic parameter sweep, not normal recipe playback.
     * Renderer time stays zero while normalized progress spans both endpoints.
     * Every requested sample is exported; the contact sheet selects representative
     * samples for larger sequences. Prepared effects use normal recipe playback instead.
     * @param recipe resolved ordinary-effect recipe
     * @param source unchanged still image
     * @param samples number of comparison samples
     * @param fps GIF presentation frame rate
     * @param gif whether to write a GIF
     * @param folder chosen output directory
     * @return output directory containing the configuration and comparison
     * @throws IOException if writing fails
     */
    static Path exportArtisticSweep(Recipe recipe, BufferedImage source, int samples,
                                   double fps, boolean gif, Path folder) throws IOException {
        validateArtisticSweep(recipe, source, samples, fps, gif);
        Files.createDirectories(folder);
        Files.writeString(folder.resolve("recipe.json"), RecipeJsonCodec.encodeRecipe(recipe));
        writeImage(source, folder.resolve("original.png"));
        var grid = new ComparisonGrid();
        grid.add("Original", source);
        try (var sequence = gif ? new GifSequence(folder.resolve("preview.gif"), fps) : null) {
            for (int sample = 0; sample < samples; sample++) {
                double progress = samples == 1 ? 0 : (double) sample / (samples - 1);
                BufferedImage result = EffectPipeline.apply(source,
                        EffectStepFactory.createPreviewEffectSteps(recipe.stack(), 0, progress));
                writeFrame(result, folder, sample, sequence);
                if (ComparisonGrid.shouldIncludeFrame(sample, samples)) {
                    grid.add(String.format(Locale.ROOT, "Sample %d | %.1f%%", sample, 100 * progress), result);
                }
            }
        }
        grid.write(folder.resolve("comparison.png"));
        return folder;
    }

    /** Checks the independent sweep's presentation, work budget and renderer eligibility.
     * @param recipe resolved ordinary-effect recipe
     * @param source unchanged still image
     * @param samples planned sample count
     * @param fps presentation rate
     * @param gif whether GIF timing constraints apply
     */
    static void validateArtisticSweep(Recipe recipe, BufferedImage source, int samples, double fps, boolean gif) {
        validatePresentation(samples, fps, gif);
        ComparisonGrid.validatePanelCount(1L + Math.min(samples, ComparisonGrid.MAX_FRAME_PANELS));
        ExportLimits.addPixels(0, (long) source.getWidth() * source.getHeight(), samples + 1L);
        // Sweeps use the ordinary parameter-preview contract, not prepared geometry playback.
        if (recipe.stack().entries().stream().anyMatch(entry ->
                entry.trajectory().parameterPolicy().getDefinition().requiresPreparation())) {
            throw new IllegalArgumentException("Prepared effects require normal recipe playback");
        }
    }

    /**
     * Checks the output count and the GIF format's centisecond presentation limits.
     * @param frames planned output samples
     * @param fps positive presentation rate
     * @param gif whether GIF timing limits apply
     */
    static void validatePresentation(int frames, double fps, boolean gif) {
        ExportLimits.checkFrames(frames);
        if (!Double.isFinite(fps) || fps <= 0) throw new IllegalArgumentException("Positive finite FPS required");
        if (gif && (fps > 100 || fps < 1.0 / 655.35)) {
            throw new IllegalArgumentException("GIF FPS outside centisecond timing limits");
        }
    }

    /**
     * Writes the authoritative lossless frame and, if requested, its GIF presentation copy.
     * @param image rendered frame
     * @param folder output directory
     * @param frame zero-based frame index
     * @param sequence optional open GIF writer, owned by the caller
     * @throws IOException if either write fails
     */
    private static void writeFrame(BufferedImage image, Path folder, int frame, GifSequence sequence) throws IOException {
        writeImage(image, folder.resolve(formatFrameFilename(frame)));
        if (sequence != null) sequence.append(image);
    }

    /** Formats the output frame name.
     * @param frame zero-based frame index
     * @return sortable, fixed-width PNG filename
     */
    static String formatFrameFilename(int frame) { return String.format(Locale.ROOT, "frame-%06d.png", frame); }
    /** Writes a lossless PNG using the installed Java image writer.
     * @param image pixels to write
     * @param path destination file
     * @throws IOException if no writer is available or writing fails
     */
    static void writeImage(BufferedImage image, Path path) throws IOException {
        // Match ImageIO's file-replacement behavior, but let stream-opening failures
        // propagate to the caller instead of emitting file-provider diagnostics.
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Choose a PNG file: " + path);
        Files.deleteIfExists(path);
        try (var stream = new FileImageOutputStream(path.toFile())) {
            if (!ImageIO.write(image, "png", stream)) throw new IOException("PNG writer unavailable");
        }
    }
    /** Owns one GIF writer and its stream for the duration of an export. */
    private static final class GifSequence implements AutoCloseable {
        /** Java ImageIO GIF writer. */
        private final ImageWriter writer;
        /** Destination stream owned by this sequence. */
        private final ImageOutputStream stream;
        /** Uniform presentation delay in centiseconds, independent of recipe time. */
        private final int delay;
        /** Whether the first image and looping metadata still need to be written. */
        private boolean first = true;
        /** Width established by the first appended frame. */
        private int width;
        /** Height established by the first appended frame. */
        private int height;
        /** Opens a GIF sequence and establishes a centisecond presentation delay.
         * @param path output file
         * @param fps validated presentation frame rate
         * @throws IOException if no GIF writer or output stream is available
         */
        GifSequence(Path path, double fps) throws IOException {
            delay = Math.max(1, (int) Math.round(100 / fps));
            var writers = ImageIO.getImageWritersByFormatName("gif");
            if (!writers.hasNext()) throw new IOException("GIF writer unavailable");
            writer = writers.next();
            try {
                stream = new FileImageOutputStream(path.toFile());
            } catch (IOException | RuntimeException failure) {
                writer.dispose();
                throw failure;
            }
            try { writer.setOutput(stream); writer.prepareWriteSequence(null); }
            catch (IOException | RuntimeException e) { writer.dispose(); stream.close(); throw e; }
        }
        /** Writes one frame; GIF quantization is handled by the Java image writer.
         * @param image frame with the same dimensions as earlier frames
         * @throws IOException if dimensions differ or writing fails
         */
        void append(BufferedImage image) throws IOException {
            if (first) { width = image.getWidth(); height = image.getHeight(); }
            if (image.getWidth() != width || image.getHeight() != height) throw new IOException("GIF frames must share dimensions");
            var params = writer.getDefaultWriteParam();
            var metadata = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(image), params);
            String format = metadata.getNativeMetadataFormatName();
            var root = (IIOMetadataNode) metadata.getAsTree(format);
            var control = (IIOMetadataNode) root.getElementsByTagName("GraphicControlExtension").item(0);
            control.setAttribute("delayTime", Integer.toString(delay));
            if (first) {
                var extensions = new IIOMetadataNode("ApplicationExtensions");
                var loop = new IIOMetadataNode("ApplicationExtension");
                loop.setAttribute("applicationID", "NETSCAPE"); loop.setAttribute("authenticationCode", "2.0");
                loop.setUserObject(new byte[]{1, 0, 0}); extensions.appendChild(loop); root.appendChild(extensions);
            }
            metadata.setFromTree(format, root);
            writer.writeToSequence(new IIOImage(image, null, metadata), params);
            first = false;
        }
        /** Finishes the sequence and releases the image writer and stream.
         * @throws IOException if finalization or closing fails
         */
        @Override public void close() throws IOException {
            try { if (!first) writer.endWriteSequence(); }
            finally { writer.dispose(); stream.close(); }
        }
    }
}
