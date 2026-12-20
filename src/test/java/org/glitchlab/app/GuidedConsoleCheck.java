package org.glitchlab.app;

import org.glitchlab.api.generation.EffectParameterPolicy;

import org.glitchlab.api.stack.*;

import org.glitchlab.api.generation.ActivationCurve;
import org.glitchlab.api.generation.ArtisticExampleParameterGenerator;
import org.glitchlab.api.generation.InterpolationMode;
import java.awt.image.BufferedImage;
import java.io.IOException;
import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.RecipeJsonCodec;
import org.glitchlab.api.recipe.RecipeRenderer;
import org.glitchlab.api.recipe.FrameSource;
import org.glitchlab.api.generation.SamplingOptions;
import org.glitchlab.api.generation.SamplingPolicy;
import javax.imageio.ImageIO;
import java.nio.file.*;
import java.util.*;

/** Verifies the guided layer's new artistic comparison and output-publication contracts. */
public final class GuidedConsoleCheck {
    /** Utility test class; not instantiated. */
    private GuidedConsoleCheck() { }

    /** Runs guided input, rendering and publication checks.
     * @throws IOException if a test file cannot be accessed
     */
    public static void run() throws IOException {
        verifyArtisticBounds();
        Path workspace = Files.createTempDirectory("glitch-guided-check-");
        try {
            Path source = workspace.resolve("input.png");
            RecipeExporter.writeImage(new BufferedImage(16, 12, BufferedImage.TYPE_INT_ARGB), source);
            Path output = workspace.resolve("output");
            Path first = OutputWorkspace.prepareOutputDirectory(output, false, List.of(source));
            Path prior = Files.writeString(first.resolve("prior.txt"), "preserve until consent");
            Path appended = OutputWorkspace.prepareOutputDirectory(output, false, List.of(source));
            require(Files.exists(prior) && Files.isDirectory(appended), "Keeping output removed existing contents");
            Path nestedSource = Files.copy(source, output.resolve("input.png"));
            expectFailure(() -> OutputWorkspace.prepareOutputDirectory(output, true, List.of(nestedSource)));
            require(Files.exists(nestedSource), "Replacement deleted an input image");
            Files.delete(nestedSource);
            OutputWorkspace.prepareOutputDirectory(output, true, List.of(source));
            require(!Files.exists(prior) && !Files.exists(appended), "Confirmed replacement retained prior output");
            verifyGuidedTypedExports(workspace);
            verifyRejectedArtisticExports(workspace);
            verifyFrameCountBoundaries();
            verifyConstantSampling();
        } finally {
            try (var entries = Files.walk(workspace)) {
                for (Path path : entries.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Guided CLI: artistic bounds, typed still/morph/comparison/animation exports, exact durations, seed retention, rebinding and destination safety passed");
    }

    /**
     * Exercises the actual guided console rather than only calling exporter methods.
     * @param workspace isolated temporary directory
     * @throws IOException if a generated image or configuration cannot be read
     */
    private static void verifyGuidedTypedExports(Path workspace) throws IOException {
        Path source = workspace.resolve("guided-source.png");
        Path target = workspace.resolve("guided-target.png");
        BufferedImage sourceImage = createImage(16, 12, 15);
        BufferedImage targetImage = createImage(16, 12, 27);
        RecipeExporter.writeImage(sourceImage, source);
        RecipeExporter.writeImage(targetImage, target);

        Path stillOutput = workspace.resolve("guided-still");
        String stillConsole = runGuided(stillOutput, String.join("\n",
                "1", // single ordinary effect
                "4", "1", "", // RGB split, preferred parameters, accept fresh renderer seed
                "1", "1", source.toString(), "0", // finish recipe, still, bind media, time zero
                "n", ""));
        var stillRecipe = readRecipe(stillOutput.resolve("recipe.json"));
        var suggestion = java.util.regex.Pattern.compile("Renderer seed \\[(-?\\d+)\\]").matcher(stillConsole);
        require(suggestion.find(), "Renderer seed suggestion missing");
        require(stillRecipe.stack().entries().getFirst().seed() == Long.parseLong(suggestion.group(1)),
                "Accepted seed suggestion was not saved exactly");

        Path editedOutput = workspace.resolve("guided-edited-stack");
        runGuided(editedOutput, String.join("\n", "2", "2", // two effects
                "4", "1", "-5", "4", "1", "6", // explicit initial seeds
                "2", "1", "", "1", "", // edit first effect; keep effect kind and renderer seed
                "1", // finish guided stack
                "1", "1", source.toString(), "0", "n", ""));
        var editedEntries = readRecipe(editedOutput.resolve("recipe.json")).stack().entries();
        require(editedEntries.size() == 2 && editedEntries.getFirst().seed() == -5
                && editedEntries.getLast().seed() == 6, "Guided editing changed renderer seeds");

        Path animationOutput = workspace.resolve("guided-animation");
        runGuided(animationOutput, String.join("\n",
                "4", "2", "1.2", // manual timed parameter animation, exact duration
                "1", "4", "1", "-123", // one RGB split, preferred, explicit renderer seed
                "", // retain preferred end parameters via shared adapter
                "1", "2", source.toString(), "2", "n", // accept, animate, bind, FPS, no GIF
                "n", ""));
        Path animationFrames = animationOutput;
        var animationRecipe = readRecipe(animationOutput.resolve("recipe.json"));
        require(animationRecipe.durationSeconds() == 1.2, "Guided duration was rounded");
        var entry = animationRecipe.stack().entries().getFirst();
        require(entry.trajectory().keyframes().getLast().seconds() == 1.2, "Endpoint was rounded");
        require(entry.seed() == -123, "Explicit animation seed was lost");
        verifyRecipeFrames(animationRecipe, Map.of("source", FrameSource.fromStillImage(sourceImage)),
                animationFrames, 2);
        // Bind the saved ordinary recipe to another image without editing JSON.
        Path reboundOutput = workspace.resolve("guided-rebound");
        runGuided(reboundOutput, String.join("\n", "7", animationOutput.resolve("recipe.json").toString(),
                "1", "1", target.toString(), ".75", "n", ""));
        var reboundRecipe = readRecipe(reboundOutput.resolve("recipe.json"));
        require(reboundRecipe.equals(animationRecipe), "Rebinding changed the saved recipe");
        var rebound = RecipeRenderer.prepareRecipe(animationRecipe, Map.of("source", FrameSource.fromStillImage(targetImage)));
        BufferedImage actualRebound = ImageIO.read(reboundOutput.resolve("frame-000000.png").toFile());
        BufferedImage expectedRebound = rebound.renderFrameAtTime(.75);
        require(Arrays.equals(expectedRebound.getRGB(0, 0, 16, 12, null, 0, 16),
                actualRebound.getRGB(0, 0, 16, 12, null, 0, 16)), "Guided rebound frame differs");

        Path morphOutput = workspace.resolve("guided-morph");
        runGuided(morphOutput, String.join("\n",
                "5", ".35", "n", "n", // forward duration, no return, default physical settings
                "n", "-9", // no following effects, explicit morph seed
                "1", "2", source.toString(), target.toString(), "4", "n", // accept, animate, bind references
                "n", ""));
        var morphRecipe = readRecipe(morphOutput.resolve("recipe.json"));
        require(morphRecipe.durationSeconds() == .35, "Morph duration was rounded");
        verifyRecipeFrames(morphRecipe, Map.of("source", FrameSource.fromStillImage(sourceImage),
                "target", FrameSource.fromStillImage(targetImage)), morphOutput, 4);
        Path comparisonOutput = workspace.resolve("guided-comparison");
        runGuided(comparisonOutput, String.join("\n",
                "4", "3", source.toString(), // generated animated comparison
                "2", "1.2", "n", // exact duration and no GIF
                "1", "1", "Test variant", "7", "2", // one variant, one VHS roll, uniform sampling
                Long.toString(Long.MIN_VALUE), Long.toString(Long.MAX_VALUE),
                "y", "1", // vary parameters, full activation
                "n", ""));
        var comparisonRecipe = readRecipe(comparisonOutput.resolve("variant-1/recipe.json"));
        require(comparisonRecipe.durationSeconds() == 1.2, "Comparison duration was rounded");
        require(comparisonRecipe.stack().entries().getFirst().seed() == Long.MAX_VALUE, "Extreme renderer seed was lost");
        require(comparisonRecipe.stack().entries().getFirst().trajectory().keyframes().getLast().seconds() == 1.2,
                "Generated keyframe endpoint was rounded");
        verifyRecipeFrames(comparisonRecipe, Map.of("source", FrameSource.fromStillImage(sourceImage)),
                comparisonOutput.resolve("variant-1"), 2);
        require(!Files.exists(comparisonOutput.resolve("parameters.csv"))
                && !Files.exists(comparisonOutput.resolve("experiment.properties")), "Obsolete metadata was written");
        verifyGuidedAdvancedRoundTrip(workspace, source);
        verifySharedManualInput(workspace, source);
        verifyArtisticWorkflows(workspace, source, sourceImage);
        System.out.println("Application: guided/advanced round trip, typed export, media rebinding and artistic comparisons passed");
    }

    /** Verifies that the advanced builder receives and returns the current guided recipe,
     * including history across re-entry, before Main binds media and exports it.
     * @param workspace isolated test directory
     * @param source input image
     * @throws IOException if configuration or output cannot be read
     */
    private static void verifyGuidedAdvancedRoundTrip(Path workspace, Path source) throws IOException {
        Path destination = workspace.resolve("guided-advanced");
        runGuided(destination, String.join("\n",
                "1", "4", "1", "-123", // guided RGB split with fixed renderer seed
                "2", // enter advanced editing with that occurrence
                "1", "custom-source", "2", "1", ".5", "1", // modify source identifier, duration and pause
                "3", "1", "", "n", "-456", "", "", "", "n", // edit seed only
                "0", "2", "13", "14", "0", // return, re-enter, undo then redo, return
                "3", "1", // inspect then finish recipe
                "1", source.toString(), ".75", "n", ""));
        Recipe recipe = readRecipe(destination.resolve("recipe.json"));
        require(recipe.sourceId().equals("custom-source") && recipe.durationSeconds() == 2,
                "Advanced source schedule was lost on return");
        require(recipe.sourcePauses().equals(List.of(new Recipe.SourcePause(.5, 1))), "Source pause lost");
        require(recipe.stack().entries().size() == 1 && recipe.stack().entries().getFirst().seed() == -456,
                "Guided occurrence or advanced edit was lost");
        var expected = RecipeRenderer.prepareRecipe(recipe, Map.of("custom-source", MediaSources.openFrameSource(source, 0)))
                .renderFrameAtTime(.75);
        var actual = ImageIO.read(destination.resolve("frame-000000.png").toFile());
        require(Arrays.equals(expected.getRGB(0,0,16,12,null,0,16), actual.getRGB(0,0,16,12,null,0,16)),
                "Returned configuration was not used by Main");
    }

    /** Verifies native manual values and partial input in both builders, including per-field prompts.
     * @param workspace isolated test directory
     * @param source input image
     * @throws IOException if the exported configuration cannot be read
     */
    private static void verifySharedManualInput(Path workspace, Path source) throws IOException {
        Path destination = workspace.resolve("shared-manual");
        runGuided(destination, String.join("\n", "1", "4", "3", "-71", ":fields", ".07", "45",
                "2", // advanced edit of the same native parameter values
                "3", "1", "", "y", "1", "0", ",90", "HOLD", "", "", "", "", "n", "0",
                "1", "1", source.toString(), "0", "n", ""));
        var recipe = readRecipe(destination.resolve("recipe.json"));
        var entry = recipe.stack().entries().getFirst();
        require(entry.seed() == -71, "Manual edit changed renderer seed");
        require(entry.trajectory().keyframes().getFirst().value().equals(new org.glitchlab.effects.RGBSplitEffect.Parameters(.07,90)),
                "Blank field did not preserve the guided parameter value");
    }

    /** Exercises both artistic workflows through Main, including independent sweep semantics.
     * @param workspace isolated test directory
     * @param source input file
     * @param sourceImage pixels for the independent reference rendering
     * @throws IOException if output cannot be read
     */
    private static void verifyArtisticWorkflows(Path workspace, Path source, BufferedImage sourceImage) throws IOException {
        Path comparison = workspace.resolve("compare-all");
        runGuided(comparison, String.join("\n", "6", source.toString(), "3", "1", "2", "n", ""));
        require(Files.isRegularFile(comparison.resolve("comparison.png")), "Missing all-effect comparison grid");
        for (int index = 1; index <= ReviewCheck.ordinaryPolicies().size() * 3; index++) {
            require(Files.isRegularFile(comparison.resolve("variant-" + index + "/recipe.json")),
                    "Missing labeled weak/preferred/strong variant " + index);
        }
        // Each ordinary effect's weak/strong pair must form a technically valid sweep.
        var ordinaryPolicies = ReviewCheck.ordinaryPolicies();
        for (int effectIndex = 0; effectIndex < ordinaryPolicies.size(); effectIndex++) {
            var parameterPolicy = ordinaryPolicies.get(effectIndex);
            Path sweep = workspace.resolve("explore-" + parameterPolicy.getName());
            int samples = 3;
            runGuided(sweep, String.join("\n", "9", source.toString(), Integer.toString(effectIndex + 1),
                    "-9", Integer.toString(samples), "n", ""));
            var recipe = readRecipe(sweep.resolve("recipe.json"));
            for (int index = 0; index < samples; index++) {
                double progress = (double) index / (samples - 1);
                var expected = org.glitchlab.api.EffectPipeline.apply(sourceImage,
                        EffectStepFactory.createPreviewEffectSteps(recipe.stack(), 0, progress));
                var actual = ImageIO.read(sweep.resolve(RecipeExporter.formatFrameFilename(index)).toFile());
                require(Arrays.equals(expected.getRGB(0,0,16,12,null,0,16), actual.getRGB(0,0,16,12,null,0,16)),
                        "Artistic sweep differs for " + parameterPolicy + " sample " + index);
            }
            require(Files.isRegularFile(sweep.resolve("comparison.png")), "Missing artistic grid");
        }
    }

    /** Exercises both interactive artistic routes with a work budget too small for export.
     * @param workspace isolated test workspace
     * @throws IOException if the fixtures cannot be created
     */
    private static void verifyRejectedArtisticExports(Path workspace) throws IOException {
        Path root = Files.createDirectory(workspace.resolve("rejected-artistic"));
        Path input = Files.createDirectory(root.resolve("input"));
        Path output = Files.createDirectory(root.resolve("output"));
        Path sentinel = Files.writeString(output.resolve("prior.txt"), "keep me");
        RecipeExporter.writeImage(new BufferedImage(16, 12, BufferedImage.TYPE_INT_ARGB), input.resolve("source.png"));
        String key = "glitchlab.maxExportPixels";
        String old = System.getProperty(key);
        try {
            System.setProperty(key, "200");
            for (String script : List.of("6\nsource.png\n1\n1\n2\nn\n", "9\nsource.png\n1\n2\n3\nn\n")) {
                String captured = ConsoleTestOutput.capture(() -> {
                    try (var scanner = new Scanner(script)) { new Main(scanner, root).run(); }
                });
                require(captured.contains("Export pixel-work limit exceeded"), "Expected work-limit failure: " + captured);
                require(Files.readString(sentinel).equals("keep me"), "Rejected artistic export deleted prior output");
            }
        } finally {
            if (old == null) System.clearProperty(key); else System.setProperty(key, old);
        }
        key = "glitchlab.maxComparisonPixels";
        old = System.getProperty(key);
        try {
            System.setProperty(key, "100000");
            for (String script : List.of("6\nsource.png\n1\n1\n2\nn\n", "9\nsource.png\n1\n2\n3\nn\n")) {
                String captured = ConsoleTestOutput.capture(() -> {
                    try (var scanner = new Scanner(script)) { new Main(scanner, root).run(); }
                });
                require(captured.contains("Comparison contact-sheet pixel limit exceeded"), "Expected grid-limit failure: " + captured);
                require(Files.readString(sentinel).equals("keep me"), "Rejected contact sheet deleted prior output");
            }
        } finally {
            if (old == null) System.clearProperty(key); else System.setProperty(key, old);
        }
    }

    /** Checks exact binary64 time boundaries and positive-duration underflow.
     * @throws IllegalArgumentException if the shared schedule calculation rejects a valid case
     */
    private static void verifyFrameCountBoundaries() {
        require(ExportLimits.calculateFrameCount(0, 24) == 1, "Zero-duration schedule");
        require(ExportLimits.calculateFrameCount(1.2, 2) == 4, "Fractional final interval");
        require(ExportLimits.calculateFrameCount(1e-300, 1e-300) == 2, "Underflow still has two endpoints");
        for (int index = 1; index < 101; index++) {
            double exactTime = index / 29.97;
            require(ExportLimits.calculateFrameCount(exactTime, 29.97) == index + 1,
                    "Exact frame boundary " + index);
            require(ExportLimits.calculateFrameCount(Math.nextUp(exactTime), 29.97) == index + 2,
                    "Immediately after frame boundary " + index);
        }
    }

    /** Confirms the direct constant sampler is identical to the previous one-keyframe generation path. */
    private static void verifyConstantSampling() {
        for (var parameterPolicy : ReviewCheck.ordinaryPolicies()) {
            for (var samplingPolicy : SamplingPolicy.values()) {
                for (long seed = 0; seed < 100; seed++) {
                    var options = new SamplingOptions(samplingPolicy);
                    Object previous = parameterPolicy.createParameterTrajectory(seed, options, List.of(0.0),
                            InterpolationMode.SMOOTH).keyframes().getFirst().value();
                    require(previous.equals(parameterPolicy.sampleParameters(seed, options)), "Changed constant sampling: " + parameterPolicy);
                }
            }
        }
        System.out.println("Guided constant sampling: 4,500 reference comparisons passed");
    }

    /** Runs a guided interaction in an isolated CLI workspace and preserves its output for assertions.
     * @param destination location for the finished fixture
     * @param commands newline-separated answers
     * @return captured console output
     * @throws IOException if the fixture cannot be created or moved
     */
    private static String runGuided(Path destination, String commands) throws IOException {
        String output = CLITestWorkspace.runApplication(destination, commands);
        require(!output.contains("Error:") && output.contains("Generation complete."), "Guided export failed: " + output);
        return output;
    }

    /** Reads the authoritative typed JSON configuration.
     * @param path recipe JSON file
     * @return decoded recipe
     * @throws IOException if reading fails
     */
    private static Recipe readRecipe(Path path) throws IOException {
        return RecipeJsonCodec.decodeRecipe(Files.readString(path));
    }

    /** Compares each exported frame to a direct library invocation at the exact requested time.
     * @param recipe resolved configuration
     * @param sources bound input providers
     * @param folder numbered frame output directory
     * @param fps requested output FPS
     * @throws IOException if image reading fails
     */
    private static void verifyRecipeFrames(Recipe recipe, Map<String, FrameSource> sources, Path folder, double fps)
            throws IOException {
        var prepared = RecipeRenderer.prepareRecipe(recipe, sources);
        int frames = ExportLimits.calculateFrameCount(recipe.durationSeconds(), fps);
        for (int frame = 0; frame < frames; frame++) {
            double time = frame == frames - 1 ? recipe.durationSeconds() : frame / fps;
            BufferedImage expected = prepared.renderFrameAtTime(time);
            BufferedImage actual = ImageIO.read(folder.resolve("frame-%06d.png".formatted(frame)).toFile());
            require(expected.getWidth() == actual.getWidth() && expected.getHeight() == actual.getHeight()
                    && Arrays.equals(expected.getRGB(0, 0, expected.getWidth(), expected.getHeight(), null, 0, expected.getWidth()),
                    actual.getRGB(0, 0, actual.getWidth(), actual.getHeight(), null, 0, actual.getWidth())),
                    "Guided output differs at " + time + " in " + folder);
        }
        require(!Files.exists(folder.resolve("frame-%06d.png".formatted(frames))), "Unexpected extra frame");
    }

    /** Creates a deterministic small source with a distinct pixel pattern.
     * @param width horizontal pixels
     * @param height vertical pixels
     * @param seed image generation seed
     * @return independently owned image
     */
    private static BufferedImage createImage(int width, int height, int seed) {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        var random = new Random(seed);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) image.setRGB(x, y, 0xff000000 | random.nextInt(1 << 24));
        }
        return image;
    }

    /** Checks explicit weak and strong comparison values against native rendering. */
    private static void verifyArtisticBounds() {
        for (var kind : ReviewCheck.ordinaryPolicies()) {
            for (boolean strong : new boolean[]{false, true}) {
                verifyArtisticBound(kind, strong
                        ? ArtisticExampleParameterGenerator.Strength.STRONG : ArtisticExampleParameterGenerator.Strength.WEAK);
            }
        }
    }

    /** Verifies an artistic example is a typed value accepted unchanged by normal rendering.
     * @param policy ordinary effect policy
     * @param strength representative artistic setting
     * @param <P> parameter type
     */
    private static <P> void verifyArtisticBound(org.glitchlab.api.generation.EffectParameterPolicy<P> policy,
                                                ArtisticExampleParameterGenerator.Strength strength) {
        P target = ArtisticExampleParameterGenerator.generate(policy.getDefinition(), strength);
        var track = new EffectStackEntry<>(1, 0, policy.createConstantTrajectory(target), org.glitchlab.api.EffectRegion.FULL_IMAGE);
        require(EffectStepFactory.createEffectStepAtTime(track, 0).orElseThrow().parameters().equals(target),
                "Incorrect bound target: " + policy.getName());
    }

    /** Test operation that may fail at the filesystem boundary. */
    @FunctionalInterface
    private interface Action {
        /** Executes a test operation.
         * @throws IOException if the operation fails
         */
        void run() throws IOException;
    }

    /** Requires a publication operation to report failure.
     * @param action operation expected to fail
     * @throws IOException declared by the test operation
     */
    private static void expectFailure(Action action) throws IOException {
        try { action.run(); } catch (IOException expected) { return; }
        throw new AssertionError("Expected publication failure");
    }

    /** Asserts a test condition with a diagnostic message.
     * @param condition expected true condition
     * @param message failure diagnostic
     */
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
