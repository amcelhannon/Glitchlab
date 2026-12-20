package org.glitchlab.app;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import org.glitchlab.api.EffectPipeline;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.generation.EffectParameterPolicies;
import org.glitchlab.api.generation.InterpolationMode;
import org.glitchlab.api.generation.Keyframe;
import org.glitchlab.api.morph.VoronoiMorphEffect;
import org.glitchlab.api.morph.VoronoiMorphParameters;
import org.glitchlab.api.recipe.FrameSource;
import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.RecipeJsonCodec;
import org.glitchlab.api.recipe.RecipeRenderer;
import org.glitchlab.api.stack.EffectStack;
import org.glitchlab.api.stack.EffectStackEntry;
import org.glitchlab.api.stack.EffectStepFactory;
import org.glitchlab.effects.VHSRollEffect;

/** Compares actual exported PNGs against normal recipe and artistic-preview references. */
public final class RecipeExportCheck {
    /** Prevents instantiation of this stateless check. */
    private RecipeExportCheck() { }

    /** Runs playback, sweep and lazy moving-source checks in an isolated workspace.
     * @throws IOException if media or export access fails
     */
    public static void run() throws IOException {
        Path workspace = Files.createTempDirectory("glitch-recipe-export-");
        try {
            verifyNormalPlaybackAndSweep(workspace);
            verifyMovingSource(workspace);
            verifyArbitraryBindingsAndStillTime(workspace);
        } finally {
            try (var paths = Files.walk(workspace)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Recipe export: 5 playback frames, 5 independent sweep frames, 7 moving frames, exact/fractional seeks and independent source ownership passed");
    }

    /** Verifies that real-time integration differs from an independent parameter sweep.
     * @param workspace temporary output directory
     * @throws IOException if export or reading fails
     */
    private static void verifyNormalPlaybackAndSweep(Path workspace) throws IOException {
        BufferedImage source = createImage(19, 13, 3);
        Path sourcePath = workspace.resolve("still.png");
        RecipeExporter.writeImage(source, sourcePath);
        var stack = createVariableFrequencyStack();
        double fps = 2;
        int frames = 5;
        var recipe = new Recipe("source", stack, 2, List.of());
        var prepared = RecipeRenderer.prepareRecipe(recipe, Map.of("source", FrameSource.fromStillImage(source)));
        Path playback = RecipeExporter.exportRecipe(recipe, Map.of("source", MediaSources.openFrameSource(sourcePath, 0)),
                fps, false, workspace.resolve("playback"));
        var sweepRecipe = new Recipe("source", stack);
        Path sweep = RecipeExporter.exportArtisticSweep(sweepRecipe, source, frames, fps, false, workspace.resolve("sweep"));
        if (!recipe.equals(RecipeJsonCodec.decodeRecipe(Files.readString(playback.resolve("recipe.json"))))) {
            throw new AssertionError("Exported recipe did not preserve normal playback configuration");
        }
        if (!sweepRecipe.equals(RecipeJsonCodec.decodeRecipe(Files.readString(sweep.resolve("recipe.json"))))) {
            throw new AssertionError("Artistic sweep configuration changed");
        }
        boolean different = false;
        for (int frame = 0; frame < frames; frame++) {
            BufferedImage actualPlayback = readExportedFrame(playback, frame);
            BufferedImage actualSweep = readExportedFrame(sweep, frame);
            assertImagesEqual(prepared.renderFrameAtTime(frame / fps), actualPlayback, "Normal playback " + frame);
            var expectedSweep = EffectPipeline.apply(source, EffectStepFactory.createPreviewEffectSteps(
                    stack, 0, (double) frame / (frames - 1)));
            assertImagesEqual(expectedSweep, actualSweep, "Independent sweep " + frame);
            different |= !Arrays.equals(readARGBPixels(actualPlayback), readARGBPixels(actualSweep));
        }
        if (!different) throw new AssertionError("Test must distinguish playback from preview sweep");
    }

    /** Verifies exact frame boundaries and fractional times without relying on prior seeks.
     * @param workspace temporary directory
     * @throws IOException if writing or reading source images fails
     */
    private static void verifyMovingSource(Path workspace) throws IOException {
        Path directory = Files.createDirectory(workspace.resolve("sequence"));
        int count = 7;
        double fps = 29.97;
        BufferedImage[] images = new BufferedImage[count];
        for (int index = count - 1; index >= 0; index--) {
            images[index] = createImage(19, 13, index + 7);
            RecipeExporter.writeImage(images[index], directory.resolve("%02d.png".formatted(index)));
        }
        FrameSource provider = MediaSources.openFrameSource(directory, fps);
        for (int index = count - 1; index >= 0; index--) {
            assertImagesEqual(images[index], provider.frameAt(index / fps), "Exact sequence boundary " + index);
            if (index > 0) {
                assertImagesEqual(images[index - 1], provider.frameAt(Math.nextDown(index / fps)),
                        "Immediately before sequence boundary " + index);
            }
        }
        var stack = createVariableFrequencyStack();
        var recipe = new Recipe("source", stack, (count - 1) / fps, List.of());
        var prepared = RecipeRenderer.prepareRecipe(recipe, Map.of("source", provider));
        Path output = RecipeExporter.exportRecipe(recipe, Map.of("source", provider), fps, false, workspace.resolve("moving"));
        for (int index = 0; index < count; index++) {
            assertImagesEqual(prepared.renderFrameAtTime(index / fps), readExportedFrame(output, index),
                    "Moving recipe playback " + index);
        }
        // Returned frames are independent, even though the files remain caller-owned.
        provider.frameAt(1 / fps).setRGB(0, 0, 0);
        assertImagesEqual(images[1], provider.frameAt(1 / fps), "Moving source frame ownership");
    }

    /** Verifies arbitrary identifiers, multiple references, moving-media pauses and selected-time stills.
     * @param workspace isolated destination
     * @throws IOException if reading or writing fails
     */
    private static void verifyArbitraryBindingsAndStillTime(Path workspace) throws IOException {
        var settings = new VoronoiMorphParameters(12,
                VoronoiMorphParameters.Fit.STRETCH,
                VoronoiMorphParameters.Strategy.HYBRID, 0, 0, 1, 1.5, .6);
        var mode = VoronoiMorphEffect.ContentMode.FIXED_IMAGE;
        var first = new VoronoiMorphEffect.MorphConfiguration(settings, "reference one", 0, 0, mode);
        var second = new VoronoiMorphEffect.MorphConfiguration(settings, "reference two", 0, .5, mode);
        var policy = EffectParameterPolicies.VORONOI_MORPH;
        var firstEntry = new EffectStackEntry<>(Long.MIN_VALUE, 0, policy.createConstantTrajectory(
                new VoronoiMorphEffect.Parameters(first, .5)), EffectRegion.FULL_IMAGE);
        var secondEntry = new EffectStackEntry<>(Long.MAX_VALUE, 0, policy.createConstantTrajectory(
                new VoronoiMorphEffect.Parameters(second, .75)), EffectRegion.FULL_IMAGE);
        var entries = new java.util.ArrayList<EffectStackEntry<?>>(createVariableFrequencyStack().entries());
        entries.add(firstEntry);
        entries.add(secondEntry);
        var recipe = new Recipe("main media", new EffectStack(entries), 1.2, List.of(new Recipe.SourcePause(.2, .4)));
        var sources = Map.of("main media", MediaSources.openFrameSource(workspace.resolve("sequence"), 3),
                "reference one", FrameSource.fromStillImage(createImage(19, 13, 101)),
                "reference two", FrameSource.fromStillImage(createImage(19, 13, 102)));
        var prepared = RecipeRenderer.prepareRecipe(recipe, sources);
        Path output = RecipeExporter.exportRecipe(recipe, sources, 2, false, workspace.resolve("arbitrary"));
        for (int index = 0; index < 4; index++) {
            double time = index == 3 ? 1.2 : index / 2.0;
            assertImagesEqual(prepared.renderFrameAtTime(time), readExportedFrame(output, index), "Arbitrary binding " + index);
        }
        Path still = RecipeExporter.exportStillFrame(recipe, sources, .75, workspace.resolve("selected-still"));
        assertImagesEqual(prepared.renderFrameAtTime(.75), readExportedFrame(still, 0), "Selected recipe time");
        if (Files.exists(still.resolve("frame-000001.png"))
                || !recipe.equals(RecipeJsonCodec.decodeRecipe(Files.readString(still.resolve("recipe.json"))))) {
            throw new AssertionError("Still export must retain the complete recipe");
        }
        var replacement = new java.util.HashMap<>(sources);
        replacement.put("main media", FrameSource.fromStillImage(createImage(19, 13, 999)));
        Path rebound = RecipeExporter.exportStillFrame(recipe, replacement, .75, workspace.resolve("rebound"));
        assertImagesEqual(RecipeRenderer.prepareRecipe(recipe, replacement).renderFrameAtTime(.75),
                readExportedFrame(rebound, 0), "Recipe rebound to new media");
        try (var files = Files.walk(output)) {
            if (files.anyMatch(path -> path.toString().endsWith(".properties") || path.toString().endsWith(".csv"))) {
                throw new AssertionError("Unexpected export metadata");
            }
        }
    }

    /** Creates an ordinary variable-frequency test stack.
     * @return a deterministic VHS trajectory with changing signed frequency and a non-unit endpoint */
    private static EffectStack createVariableFrequencyStack() {
        var trajectory = EffectParameterPolicies.VHS_ROLL.createParameterTrajectory(List.of(
                new Keyframe<>(0, new VHSRollEffect.Parameters(.65, .2, 1, VHSRollEffect.EdgeShape.SHARP), InterpolationMode.LINEAR),
                new Keyframe<>(2, new VHSRollEffect.Parameters(.65, .2, -1, VHSRollEffect.EdgeShape.SHARP), InterpolationMode.HOLD)));
        return new EffectStack(List.of(new EffectStackEntry<>(42, 0, trajectory, EffectRegion.FULL_IMAGE)));
    }

    /** Creates a distinct deterministic pixel pattern for a reference frame.
     * @param width image width
     * @param height image height
     * @param seed pixel-pattern seed
     * @return independently owned test image
     */
    private static BufferedImage createImage(int width, int height, int seed) {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        var random = new java.util.Random(seed);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) image.setRGB(x, y, 0xff000000 | random.nextInt(1 << 24));
        }
        return image;
    }

    /** Reads one lossless numbered frame from an export.
     * @param folder export directory
     * @param index zero-based frame number
     * @return decoded frame
     * @throws IOException if the file cannot be read
     */
    private static BufferedImage readExportedFrame(Path folder, int index) throws IOException {
        return ImageIO.read(folder.resolve("frame-%06d.png".formatted(index)).toFile());
    }

    /** Copies image pixels for exact comparison.
     * @param image input image
     * @return independent row-major ARGB pixel array
     */
    private static int[] readARGBPixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    /** Checks dimensions and exact ARGB values.
     * @param expected reference frame
     * @param actual exported or retrieved frame
     * @param message description of the failed contract
     */
    private static void assertImagesEqual(BufferedImage expected, BufferedImage actual, String message) {
        if (expected.getWidth() != actual.getWidth() || expected.getHeight() != actual.getHeight()
                || !Arrays.equals(readARGBPixels(expected), readARGBPixels(actual))) throw new AssertionError(message);
    }
}
