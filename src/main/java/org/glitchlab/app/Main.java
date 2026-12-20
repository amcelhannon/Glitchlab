package org.glitchlab.app;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.file.*;
import java.util.*;
import org.glitchlab.api.recipe.FrameSource;
import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.RecipeJsonCodec;
import org.glitchlab.api.stack.EffectStack;
import org.glitchlab.api.stack.EffectStackEntry;
import org.glitchlab.api.generation.EffectDefinition.PreparationRequest;

/** Coordinates recipe construction, media selection and export; effect behavior belongs to the library. */
public final class Main {
    /** CLI project root; not used by the explicit-path application API. */
    private final Path projectDirectory;
    /** Shared prompting rules for the application menu and export settings. */
    private final ConsoleInput console;
    /** Builder for resolved configurations, independent of media and output files. */
    private final GuidedRecipeBuilder builder;

    /** Creates a CLI session rooted at a specific project directory.
     * @param input console scanner
     * @param projectDirectory directory containing CLI input and output
     * @throws UncheckedIOException if the project directory cannot be resolved
     */
    Main(Scanner input, Path projectDirectory) {
        try { this.projectDirectory = projectDirectory.toRealPath(); }
        catch (IOException failure) { throw new UncheckedIOException("Cannot open the CLI project", failure); }
        console = new ConsoleInput(input);
        builder = new GuidedRecipeBuilder(input);
    }

    /** Starts the standalone application.
     * @param args no command-line options are required
     */
    public static void main(String[] args) {
        if (args.length != 0) {
            System.err.println("Usage: java -jar glitch-lab.jar");
            System.exit(1);
        }
        try {
            Path codeLocation = Path.of(Main.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path project = OutputWorkspace.locateCLIProjectDirectory(codeLocation, Path.of(""));
            new Main(new Scanner(System.in), project).run();
        } catch (IOException | UncheckedIOException | URISyntaxException | IllegalArgumentException failure) {
            System.err.println("Cannot locate the Glitch Lab project. Open the directory containing pom.xml and input/.");
            System.exit(1);
        }
    }

    /**
     * Processes explicit local media paths without invoking interactive prompts.
     * Relative paths resolve from the JVM working directory; absolute paths are also accepted.
     * Logical identifiers remain in the recipe, while the media session snapshots
     * native videos and owns their scratch files until export finishes.
     * @param recipe resolved configuration
     * @param mediaPaths file or directory per logical source identifier
     * @param sequenceRates frame rate per image-sequence directory; ignored for stills and native videos
     * @param outputFps requested presentation rate
     * @param gif include a GIF presentation
     * @param format optional native video container
     * @param destination requested output directory
     * @param replaceExisting explicit consent to replace existing output
     * @return actual destination (possibly a fresh child directory)
     * @throws IOException if media loading, output selection or export fails
     */
    public static Path exportAnimation(Recipe recipe, Map<String, Path> mediaPaths,
            Map<String, Double> sequenceRates, double outputFps, boolean gif, VideoFormat format,
            Path destination, boolean replaceExisting) throws IOException {
        Objects.requireNonNull(format, "format");
        try (var media = new MediaSources()) {
            var sources = openMediaBindings(media, mediaPaths, sequenceRates);
            RecipeExporter.validateRecipeExport(recipe, sources, ExportLimits.calculateFrameCount(recipe.durationSeconds(), outputFps), recipe.durationSeconds(), outputFps, gif);
            var audio = media.getNativeAudio(sources.get(recipe.sourceId()));
            String audioGraph = NativeVideoEncoder.prepareAudioGraph(recipe, outputFps, format, audio);
            Path folder = OutputWorkspace.prepareOutputDirectory(destination, replaceExisting, List.copyOf(mediaPaths.values()));
            return RecipeExporter.exportRecipe(recipe, sources, outputFps, gif, format, audio, audioGraph, folder);
        }
    }

    /**
     * Renders one selected recipe time against explicit local media bindings.
     * Relative paths resolve from the JVM working directory; absolute paths are also accepted.
     * @param recipe resolved configuration
     * @param mediaPaths file or directory per logical source identifier
     * @param sequenceRates frame rate per image-sequence directory
     * @param outputTime selected recipe time in seconds
     * @param destination requested output directory
     * @param replaceExisting explicit consent to replace existing output
     * @return actual output directory
     * @throws IOException if loading or export fails
     */
    public static Path exportStillFrame(Recipe recipe, Map<String, Path> mediaPaths,
            Map<String, Double> sequenceRates, double outputTime, Path destination,
            boolean replaceExisting) throws IOException {
        try (var media = new MediaSources()) {
            var sources = openMediaBindings(media, mediaPaths, sequenceRates);
            RecipeExporter.validateRecipeExport(recipe, sources, 1, outputTime, 1, false);
            Path folder = OutputWorkspace.prepareOutputDirectory(destination, replaceExisting, List.copyOf(mediaPaths.values()));
            return RecipeExporter.exportStillFrame(recipe, sources, outputTime, folder);
        }
    }

    /** Opens explicit logical bindings through the same loader used by interactive Main.
     * @param media session retaining decoded native frames
     * @param paths logical source identifiers and local media paths
     * @param sequenceRates source rates for image directories
     * @return resolved media providers
     * @throws IOException if any source cannot be opened
     */
    private static Map<String, FrameSource> openMediaBindings(MediaSources media, Map<String, Path> paths,
            Map<String, Double> sequenceRates) throws IOException {
        var sources = new LinkedHashMap<String, FrameSource>();
        for (var entry : paths.entrySet()) {
            sources.put(entry.getKey(), media.openMediaSource(entry.getValue(), sequenceRates.getOrDefault(entry.getKey(), 0.0)));
        }
        return sources;
    }

    /** Repeats the application menu until the user exits or closes the input stream. */
    void run() {
        System.out.println("GLITCH LAB — image processing and visual effects\nMedia and recipes are relative to input/. Exports use output/.\nPress Enter to accept defaults in brackets.");
        try {
            do {
                System.out.println("\n1. Apply individual glitch\n2. Apply multiple glitches\n3. Generate randomized variants\n"
                        + "4. Create animation\n5. Voronoi transformation\n6. Compare all ordinary effects\n"
                        + "7. Load recipe\n8. Advanced recipe construction\n9. Explore an ordinary effect\n0. Exit");
                int mode = console.readInteger("Mode", 1, 0, 9);
                if (mode == 0) return;
                try {
                    Path result = switch (mode) {
                        case 1, 2 -> configureAndExport(builder.buildStillRecipe(mode == 2), false, new ArrayList<>());
                        case 3 -> exportComparisons(false, false);
                        case 4 -> exportAnimation();
                        case 5 -> configureAndExport(builder.buildMorphRecipe(), false, new ArrayList<>());
                        case 6 -> exportComparisons(true, false);
                        case 7 -> loadRecipe();
                        case 8 -> configureAndExport(new Recipe("source", new EffectStack()), true, new ArrayList<>());
                        case 9 -> exportArtisticSweep();
                        default -> throw new AssertionError(mode);
                    };
                    if (result != null) System.out.println("\nGeneration complete. Saved to: " + OutputWorkspace.displayCLIPath(projectDirectory, result) + "/");
                } catch (IOException | UncheckedIOException | IllegalArgumentException failure) {
                    System.out.println("Error: " + OutputWorkspace.describeCLIError(projectDirectory, failure));
                }
            } while (console.readBoolean("Generate another output?", false));
        } catch (NoSuchElementException end) {
            System.out.println("\nInput closed.");
        }
    }

    /** Selects an animation construction workflow, not a separate rendering implementation.
     * @return output directory
     * @throws IOException if media loading or export fails
     */
    private Path exportAnimation() throws IOException {
        int mode = console.readMenuChoice("Animation parameters", 1,
                "Constant parameters (still or moving source)", "Manual start/end parameters", "Generated animated comparisons");
        if (mode == 3) return exportComparisons(false, true);
        return configureAndExport(builder.buildAnimationRecipe(mode == 2), false, new ArrayList<>());
    }

    /** Loads a saved recipe without requiring its original media.
     * @return output directory or null if export is cancelled
     * @throws IOException if reading or export fails
     */
    private Path loadRecipe() throws IOException {
        var inputs = new ArrayList<Path>();
        return configureAndExport(readRecipe(inputs), false, inputs);
    }

    /** Reads a CLI recipe and records its source for output safety.
     * @param inputs selected input paths
     * @return decoded configuration
     * @throws IOException if the file cannot be read
     */
    private Recipe readRecipe(List<Path> inputs) throws IOException {
        Path path = OutputWorkspace.resolveInputPath(projectDirectory, console.ask("Recipe JSON path", "recipe.json"));
        int limit = ExportLimits.encodedInputLimit();
        if (Files.size(path) > limit) throw new IllegalArgumentException("Encoded recipe byte limit exceeded");
        byte[] bytes;
        try (var stream = Files.newInputStream(path)) { bytes = stream.readNBytes(limit + 1); }
        if (bytes.length > limit) throw new IllegalArgumentException("Encoded recipe byte limit exceeded");
        // The decoder reports malformed UTF-8 rather than replacing it with unrelated characters.
        String json = java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        Recipe recipe = RecipeJsonCodec.decodeRecipe(json);
        inputs.add(path);
        return recipe;
    }

    /** Saves a recipe without binding media or rendering, using the fixed CLI output policy.
     * @param recipe configuration to save
     * @param inputs selected input paths
     * @return output directory
     * @throws IOException if replacement or writing fails
     */
    private Path saveRecipe(Recipe recipe, List<Path> inputs) throws IOException {
        String json = RecipeJsonCodec.encodeRecipe(recipe);
        Path folder = prepareCLIOutputDirectory(inputs);
        Files.writeString(folder.resolve("recipe.json"), json);
        return folder;
    }

    /** Completes recipe editing, binds its final logical identifiers, and chooses one output mode.
     * @param initialRecipe initial guided or loaded configuration
     * @param startAdvanced enter detailed editing before showing guided options
     * @param inputs selected input paths that must not be replaced
     * @return output directory, or null when cancelled
     * @throws IOException if loading or writing fails
     */
    private Path configureAndExport(Recipe initialRecipe, boolean startAdvanced, List<Path> inputs) throws IOException {
        Recipe recipe = builder.finishRecipe(initialRecipe, startAdvanced, new AdvancedRecipeBuilder.RecipeFiles() {
            /** {@inheritDoc} */
            @Override public Recipe load() throws IOException {
                try { return readRecipe(inputs); }
                catch (IOException | IllegalArgumentException failure) {
                    throw new IOException(OutputWorkspace.describeCLIError(projectDirectory, failure), failure);
                }
            }
            /** {@inheritDoc} */
            @Override public void save(Recipe current) throws IOException {
                try {
                    Path folder = saveRecipe(current, inputs);
                    System.out.println("Saved " + OutputWorkspace.displayCLIPath(projectDirectory, folder.resolve("recipe.json")));
                } catch (IOException | IllegalArgumentException failure) {
                    throw new IOException(OutputWorkspace.describeCLIError(projectDirectory, failure), failure);
                }
            }
        });
        int mode = console.readMenuChoice("Output", recipe.durationSeconds() == 0 ? 1 : 2,
                "Still frame / preview", "Animation", "Save recipe only", "Cancel", "Native video (lossless MKV)", "Native video (MP4)");
        if (mode == 4) return null;
        if (mode == 3) {
            return saveRecipe(recipe, inputs);
        }
        try (var media = new MediaSources()) {
            Map<String, FrameSource> sources = readRecipeSources(recipe, inputs, media);
            if (mode == 1) {
                double time = console.readDecimal("Output time (seconds)", 0, 0, recipe.durationSeconds());
                RecipeExporter.validateRecipeExport(recipe, sources, 1, time, 1, false);
                return RecipeExporter.exportStillFrame(recipe, sources, time, prepareCLIOutputDirectory(inputs));
            }
            double fps = console.readDecimal("Frames per second", 24, Double.MIN_VALUE, Double.MAX_VALUE);
            boolean gif = console.readBoolean("Save GIF preview?", true);
            RecipeExporter.validateRecipeExport(recipe, sources, ExportLimits.calculateFrameCount(recipe.durationSeconds(), fps), recipe.durationSeconds(), fps, gif);
            VideoFormat format = mode == 5 ? VideoFormat.MKV : mode == 6 ? VideoFormat.MP4 : VideoFormat.NONE;
            var audio = media.getNativeAudio(sources.get(recipe.sourceId()));
            String audioGraph = NativeVideoEncoder.prepareAudioGraph(recipe, fps, format, audio);
            return RecipeExporter.exportRecipe(recipe, sources, fps, gif, format, audio, audioGraph,
                    prepareCLIOutputDirectory(inputs));
        }
    }

    /** Collects comparison options; resolved variants use the common normal-playback exporter.
     * @param all compare all ordinary effects
     * @param animated whether to render timed variants
     * @return output directory
     * @throws IOException if loading or export fails
     */
    private Path exportComparisons(boolean all, boolean animated) throws IOException {
        Path source = readImagePath("Input image", "a.png");
        double fps = animated ? console.readDecimal("Frames per second", 24, Double.MIN_VALUE, Double.MAX_VALUE) : 24;
        double duration = animated ? console.readDecimal("Duration (seconds)", 3, Double.MIN_VALUE, Double.MAX_VALUE) : 0;
        boolean gif = animated && console.readBoolean("Save GIF preview?", true);
        var variants = builder.buildComparisonVariants(all, duration);
        FrameSource provider = MediaSources.openFrameSource(source, 0);
        EffectComparisonGenerator.validateResolvedVariants(variants, provider, fps, gif);
        return EffectComparisonGenerator.exportResolvedVariants(variants, provider,
                fps, gif, prepareCLIOutputDirectory(List.of(source)));
    }

    /** Explores an effect's artistic parameter range independently of renderer time.
     * @return output directory containing individual samples, recipe and labeled grid
     * @throws IOException if loading or export fails
     */
    private Path exportArtisticSweep() throws IOException {
        Path source = readImagePath("Input image", "a.png");
        Recipe recipe = builder.buildArtisticSweep();
        int samples = console.readInteger("Number of artistic samples", 9, 1, Integer.MAX_VALUE);
        var image = MediaSources.openFrameSource(source, 0).frameAt(0);
        RecipeExporter.validateArtisticSweep(recipe, image, samples, 24, false);
        return RecipeExporter.exportArtisticSweep(recipe, image,
                samples, 24, false, prepareCLIOutputDirectory(List.of(source)));
    }

    /**
     * Binds the main source and every distinct requested reference to freshly chosen
     * media. The recipe does not contain filesystem paths or require particular IDs.
     * @param recipe resolved configuration
     * @param paths receives chosen paths so output replacement cannot delete them
     * @param media media session owning temporary decoded frames
     * @return logical media bindings
     * @throws IOException if a source cannot be opened
     */
    private Map<String, FrameSource> readRecipeSources(Recipe recipe,
                                                     List<Path> paths, MediaSources media) throws IOException {
        Map<String, FrameSource> sources = new LinkedHashMap<>();
        FrameSource mainSource = readFrameSource(recipe.sourceId(), paths, media);
        sources.put(recipe.sourceId(), mainSource);
        for (var entry : recipe.stack().entries()) {
            if (entry.trajectory().parameterPolicy().getDefinition().requiresPreparation()) {
                var request = createPreparationRequest(entry, mainSource);
                if (!sources.containsKey(request.targetSource())) {
                    sources.put(request.targetSource(), readFrameSource(request.targetSource(), paths, media));
                }
            }
        }
        return sources;
    }

    /**
     * Reads an arbitrary logical source binding without storing filesystem paths in a recipe.
     * @param identifier logical source identifier
     * @param paths collection of input paths for replacement safety
     * @param media media session owning decoded native video frames
     * @return still or moving provider
     * @throws IOException if loading fails
     */
    private FrameSource readFrameSource(String identifier, List<Path> paths, MediaSources media) throws IOException {
        String answer = console.ask("Image, video file or sequence directory for " + identifier + " (:sequence for individually chosen frames)", "a.png");
        if (answer.equals(":sequence")) {
            int count = console.readInteger("Number of source frames", 2, 2, Integer.MAX_VALUE);
            ExportLimits.checkFrames(count);
            var framePaths = new ArrayList<Path>();
            for (int index = 0; index < count; index++) framePaths.add(readImagePath("Frame " + (index + 1), "a.png"));
            paths.addAll(framePaths);
            double fps = console.readDecimal("Source frames per second", 24, Double.MIN_VALUE, Double.MAX_VALUE);
            return MediaSources.openImageSequenceSource(framePaths, fps);
        }
        Path path = OutputWorkspace.resolveInputPath(projectDirectory, answer);
        paths.add(path);
        if (Files.isDirectory(path)) {
            double fps = console.readDecimal("Source frames per second", 24, Double.MIN_VALUE, Double.MAX_VALUE);
            var framePaths = new ArrayList<Path>();
            for (Path frame : MediaSources.listImageSequencePaths(path, false)) {
                framePaths.add(OutputWorkspace.resolveInputPath(projectDirectory, projectDirectory.resolve("input").relativize(frame).toString()));
            }
            paths.addAll(framePaths);
            return MediaSources.openImageSequenceSource(framePaths, fps);
        }
        return media.openMediaSource(path, 0);
    }

    /** Reads typed reference requirements without dispatching on the effect name.
     * @param entry configured prepared effect
     * @param source main provider for dimensions
     * @param <P> concrete parameter type
     * @return preparation request for the occurrence
     */
    private static <P> PreparationRequest createPreparationRequest(EffectStackEntry<P> entry, FrameSource source) {
        var trajectory = entry.trajectory();
        return trajectory.parameterPolicy().getDefinition().createPreparationRequest(
                trajectory.keyframes().getFirst().value(), source.width(), source.height());
    }

    /**
     * Prepares the fixed CLI output directory, automatically replacing its prior contents.
     * @param inputs paths that must remain intact
     * @return directory for the export
     * @throws IOException if the directory cannot be prepared safely
     */
    private Path prepareCLIOutputDirectory(List<Path> inputs) throws IOException {
        return OutputWorkspace.prepareCLIOutputDirectory(projectDirectory, inputs);
    }

    /**
     * Prompts until a valid still-image path is supplied, resolving relative names beneath the CLI input directory.
     * @param prompt display label
     * @param fallback default file name
     * @return normalized absolute image path
     */
    private Path readImagePath(String prompt, String fallback) {
        while (true) {
            try {
                Path path = OutputWorkspace.resolveInputPath(projectDirectory, console.ask(prompt, fallback));
                if (!Files.isRegularFile(path)) {
                    throw new IOException("Choose an image file: " + OutputWorkspace.displayCLIPath(projectDirectory, path));
                }
                ExportLimits.inspect(path);
                return path;
            } catch (IOException | IllegalArgumentException e) { System.out.println("Cannot read image: " + OutputWorkspace.describeCLIError(projectDirectory, e)); }
        }
    }

}
