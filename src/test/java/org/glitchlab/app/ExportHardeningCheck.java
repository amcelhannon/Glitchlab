package org.glitchlab.app;

import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.FrameSource;
import java.util.Map;
import org.glitchlab.api.recipe.RecipeJsonCodec;
import org.glitchlab.api.stack.*;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.generation.InterpolationMode;
import org.glitchlab.api.generation.Keyframe;
import org.glitchlab.api.generation.EffectParameterPolicies;
import org.glitchlab.api.morph.VoronoiMorphEffect;
import org.glitchlab.api.morph.VoronoiMorphParameters;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;

/** Invalid requests must be rejected without creating an experiment directory. */
public final class ExportHardeningCheck {
    /** Prevents construction of this static verification utility.
     */
    private ExportHardeningCheck() { }

    /** Checks export work limits, invalid image sources and endpoint schedules before publication.
     * @throws IOException if fixture files cannot be accessed
     */
    public static void run() throws IOException {
        rejects(() -> ExportLimits.calculateFrameCount(1, 0), "positive FPS");
        var root = Files.createTempDirectory("glitch-export-guard-");
        String oldFrames = System.getProperty("glitchlab.maxExportFrames");
        String oldPixels = System.getProperty("glitchlab.maxExportPixels");
        String oldInput = System.getProperty("glitchlab.maxInputPixels");
        String oldEncoded = System.getProperty("glitchlab.maxEncodedInputBytes");
        try {
            System.setProperty("glitchlab.maxExportFrames", "3");
            System.setProperty("glitchlab.maxExportPixels", "100");
            System.setProperty("glitchlab.maxInputPixels", "1000");
            Path source = root.resolve("source.png");
            ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_ARGB), "png", source.toFile());
            Path output = root.resolve("output");
            var recipe = new Recipe("source", new EffectStack(List.of()));
            rejects(() -> ExportLimits.calculateFrameCount(1, 4), "frame limit");
            rejects(() -> RecipeExporter.exportStillFrame(recipe, Map.of("source", MediaSources.openFrameSource(source, 0)), 0, output), "pixel-work");
            if (Files.exists(output)) throw new AssertionError("Invalid export created output");
            System.setProperty("glitchlab.maxInputPixels", "99");
            rejects(() -> ExportLimits.inspect(source), "Input image pixel limit");
            System.setProperty("glitchlab.maxInputPixels", "1000");
            System.setProperty("glitchlab.maxEncodedInputBytes", "1");
            rejects(() -> MediaSources.openFrameSource(source, 0), "Encoded source byte limit");
            System.setProperty("glitchlab.maxEncodedInputBytes", "1048576");
            System.setProperty("glitchlab.maxExportPixels", "200");
            Path valid = RecipeExporter.exportStillFrame(recipe, Map.of("source", MediaSources.openFrameSource(source, 0)), 0, output);
            if (!Files.exists(valid.resolve("frame-000000.png"))) throw new AssertionError("Valid export missing");
        } finally {
            restore("glitchlab.maxExportFrames", oldFrames);
            restore("glitchlab.maxExportPixels", oldPixels);
            restore("glitchlab.maxInputPixels", oldInput);
            restore("glitchlab.maxEncodedInputBytes", oldEncoded);
            try (var paths = Files.walk(root)) { for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path); }
        }
        exportBoundaryCases();
        System.out.println("Export hardening: frame/time/pixel and encoded-source limits passed");
    }

    /** Checks image dimension compatibility, GIF timing and exact tiny-duration morph endpoints.
     * @throws IOException if fixture files cannot be accessed
     */
    private static void exportBoundaryCases() throws IOException {
        Path root = Files.createTempDirectory("glitch-export-boundaries-");
        try {
            var experiment = new EffectStack(List.of());
            Path red = root.resolve("red.png");
            Path blue = root.resolve("blue.png");
            Path wider = root.resolve("wider.png");
            var start = new BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB);
            start.setRGB(0, 0, 0xffff0000);
            start.setRGB(1, 0, 0xff0000ff);
            RecipeExporter.writeImage(start, red);
            start.setRGB(0, 0, 0xff0000ff);
            start.setRGB(1, 0, 0xffff0000);
            RecipeExporter.writeImage(start, blue);
            RecipeExporter.writeImage(new BufferedImage(3, 1, BufferedImage.TYPE_INT_ARGB), wider);
            Path rejected = root.resolve("rejected");
            rejects(() -> MediaSources.openImageSequenceSource(List.of(red, wider), 24), "share dimensions");
            rejects(() -> MediaSources.openImageSequenceSource(List.of(red, blue), Double.MIN_VALUE), "representable precision");
            FrameSource tinyTimeSource = MediaSources.openImageSequenceSource(List.of(red, blue), Double.MAX_VALUE);
            if (!(tinyTimeSource.durationSeconds() > 0) || tinyTimeSource.frameAt(tinyTimeSource.durationSeconds()).getRGB(0, 0) != 0xff0000ff) {
                throw new AssertionError("Representable subnormal timestamps must select the exact endpoint");
            }
            Path mixedDirectory = Files.createDirectory(root.resolve("mixed-source"));
            Files.copy(red, mixedDirectory.resolve("00.png"));
            Files.copy(wider, mixedDirectory.resolve("01.png"));
            rejects(() -> MediaSources.openFrameSource(mixedDirectory, 24), "share dimensions");
            var stillRecipe = new Recipe("source", experiment);
            Path redOutput = RecipeExporter.exportStillFrame(stillRecipe, Map.of("source", MediaSources.openFrameSource(red, 0)), 0, root.resolve("red-output"));
            Path wideOutput = RecipeExporter.exportStillFrame(stillRecipe, Map.of("source", MediaSources.openFrameSource(wider, 0)), 0, root.resolve("wide-output"));
            if (ImageIO.read(redOutput.resolve("frame-000000.png").toFile()).getWidth() != 2
                    || ImageIO.read(wideOutput.resolve("frame-000000.png").toFile()).getWidth() != 3) {
                throw new AssertionError("Independent still sources need not share dimensions");
            }
            var movingRecipe = new Recipe("source", experiment, 1.0 / 24, List.of());
            var movingSource = MediaSources.openImageSequenceSource(List.of(red, blue), 24);
            Path moving = RecipeExporter.exportRecipe(movingRecipe, Map.of("source", movingSource), 24, false, root.resolve("moving"));
            if (ImageIO.read(moving.resolve("frame-000001.png").toFile()).getWidth() != 2) {
                throw new AssertionError("Same-size PNG sequence must remain valid");
            }
            rejects(() -> RecipeExporter.exportRecipe(movingRecipe, Map.of("source", movingSource), 101, true, rejected), "GIF FPS");
            if (Files.exists(rejected)) throw new AssertionError("Invalid GIF created output");
            var settings = new VoronoiMorphParameters(2, VoronoiMorphParameters.Fit.STRETCH,
                    VoronoiMorphParameters.Strategy.HYBRID, 0, 0, 1, 1.5, .6);
            var configuration = new VoronoiMorphEffect.MorphConfiguration(settings, "target", 0, 0,
                    VoronoiMorphEffect.ContentMode.FIXED_IMAGE);
            var policy = EffectParameterPolicies.VORONOI_MORPH;
            var trajectory = policy.createParameterTrajectory(List.of(
                    new Keyframe<>(0, new VoronoiMorphEffect.Parameters(configuration, 0), InterpolationMode.HOLD),
                    new Keyframe<>(1e-300, new VoronoiMorphEffect.Parameters(configuration, 1), InterpolationMode.HOLD)));
            var entry = new EffectStackEntry<>(4172, 0, trajectory, EffectRegion.FULL_IMAGE);
            var recipe = new Recipe("source", new EffectStack(List.of(entry)), 1e-300, List.of());
            var sources = Map.of("source", MediaSources.openFrameSource(red, 0), "target", MediaSources.openFrameSource(blue, 0));
            Path morph = RecipeExporter.exportRecipe(recipe, sources, 1e-300, false, root.resolve("morph"));
            if (!Files.exists(morph.resolve("frame-000001.png")) || Files.exists(morph.resolve("frame-000002.png"))) {
                throw new AssertionError("Positive duration must export two endpoints");
            }
            if (ImageIO.read(morph.resolve("frame-000000.png").toFile()).getRGB(0, 0) != 0xffff0000
                    || ImageIO.read(morph.resolve("frame-000001.png").toFile()).getRGB(0, 0) != 0xff0000ff) {
                throw new AssertionError("Morph endpoint colors");
            }
            if (!recipe.equals(RecipeJsonCodec.decodeRecipe(Files.readString(morph.resolve("recipe.json"))))) {
                throw new AssertionError("Exact morph schedule was not preserved");
            }
            var finalEntry = new EffectStackEntry<>(4172, 0, policy.createConstantTrajectory(
                    new VoronoiMorphEffect.Parameters(configuration, 1)), EffectRegion.FULL_IMAGE);
            Path zero = RecipeExporter.exportRecipe(new Recipe("source", new EffectStack(List.of(finalEntry))), sources, 1e-300, false, root.resolve("zero"));
            if (Files.exists(zero.resolve("frame-000001.png"))
                    || ImageIO.read(zero.resolve("frame-000000.png").toFile()).getRGB(0, 0) != 0xff0000ff) {
                throw new AssertionError("Zero duration must export the single specified endpoint");
            }
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Export boundary regressions: mixed-dimension moving PNG/GIF and provider rejection, independent still sizes, positive/zero morph endpoints passed");
    }

    /** Restores a JVM property to its original value or removes it if previously absent.
     * @param key JVM property name
     * @param value previous property value, or null if absent
     */
    private static void restore(String key, String value) {
        if (value == null) System.clearProperty(key); else System.setProperty(key, value);
    }

    /** An export operation that may encounter filesystem errors. */
    @FunctionalInterface private interface Work {
        /** Runs the candidate export.
         * @throws IOException if the fixture cannot be accessed
         */
        void run() throws IOException;
    }
    /** Requires the supplied invalid operation to throw IllegalArgumentException.
     * @param work operation expected to fail
     * @param field expected diagnostic fragment
     * @throws IOException if fixture files cannot be accessed
     */
    private static void rejects(Work work, String field) throws IOException {
        try { work.run(); }
        catch (IllegalArgumentException e) {
            if (e.getMessage().contains(field)) return;
            throw new AssertionError("Unexpected rejection", e);
        }
        throw new AssertionError("Missing rejection: " + field);
    }
}
