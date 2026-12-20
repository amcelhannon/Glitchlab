package org.glitchlab.app;

import org.glitchlab.api.recipe.FrameSource;
import org.glitchlab.api.recipe.Recipe;
import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

/** Exports labeled groups of resolved recipes using the ordinary recipe exporter. */
final class EffectComparisonGenerator {
    /** Utility class; not instantiated. */
    private EffectComparisonGenerator() { }

    /**
     * Writes each resolved variant and a labeled grid of its middle output frame.
     * All variants share the source provider; the aggregate work limit is checked
     * before writing. The recipe exporter handles preparation and temporal evaluation.
     * @param variants labeled resolved recipes
     * @param source main still image provider for the comparison
     * @param fps output sample rate
     * @param gif whether to save GIF presentations
     * @param folder chosen output directory
     * @return directory containing the individual recipes and comparison grid
     * @throws IOException if media access or writing fails
     */
    static Path exportResolvedVariants(List<Variant> variants, FrameSource source,
                                       double fps, boolean gif, Path folder) throws IOException {
        validateResolvedVariants(variants, source, fps, gif);
        Files.createDirectories(folder);
        var comparison = new ComparisonGrid();
        // The thumbnail and file are completed while a possibly borrowed frame is stable.
        synchronized (source) {
            var original = source.frameAt(0);
            RecipeExporter.writeImage(original, folder.resolve("original.png"));
            comparison.add("Original", original);
        }
        for (int index = 0; index < variants.size(); index++) {
            var variant = variants.get(index);
            var recipe = variant.recipe();
            Path child = folder.resolve("variant-" + (index + 1));
            RecipeExporter.exportRecipe(recipe, Map.of(recipe.sourceId(), source), fps, gif, child);
            // Read the middle exported PNG instead of rendering the same frame again.
            int middle = ExportLimits.calculateFrameCount(recipe.durationSeconds(), fps) / 2;
            var image = ImageIO.read(child.resolve(RecipeExporter.formatFrameFilename(middle)).toFile());
            comparison.add((index + 1) + ": " + variant.label(), image);
        }
        comparison.write(folder.resolve("comparison.png"));
        return folder;
    }

    /** Checks every variant and the aggregate work before replacing an existing output directory.
     * @param variants labeled resolved recipes
     * @param source common still-image provider
     * @param fps presentation rate
     * @param gif whether GIF timing constraints apply
     */
    static void validateResolvedVariants(List<Variant> variants, FrameSource source, double fps, boolean gif) {
        if (variants.isEmpty()) throw new IllegalArgumentException("At least one comparison variant is required");
        ComparisonGrid.validatePanelCount(variants.size() + 1L);
        long frames = 0;
        long pixelWork = 0;
        long pixels = (long) source.width() * source.height();
        for (var variant : variants) {
            int count = ExportLimits.calculateFrameCount(variant.recipe().durationSeconds(), fps);
            RecipeExporter.validateRecipeExport(variant.recipe(), Map.of(variant.recipe().sourceId(), source),
                    count, variant.recipe().durationSeconds(), fps, gif);
            frames += count;
            ExportLimits.checkFrames(frames);
            pixelWork = ExportLimits.addPixels(pixelWork, pixels, count + 1L);
        }
    }

    /** A labeled, fully resolved comparison configuration.
     * @param label display label for the comparison grid
     * @param recipe configuration used directly during playback
     */
    record Variant(String label, Recipe recipe) { }
}
