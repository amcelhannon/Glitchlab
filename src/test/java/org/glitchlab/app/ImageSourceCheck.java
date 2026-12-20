package org.glitchlab.app;

import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.stack.EffectStack;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;

/** Checks source ownership, ordinary input validation and bounded contact sheets. */
public final class ImageSourceCheck {
    /** Prevents instantiation of the stateless check. */
    private ImageSourceCheck() { }

    /** Verifies that a newly opened still captures current pixels independently of earlier bindings.
     * @throws IOException if reading or writing fails
     */
    public static void run() throws IOException {
        int count = 0;
        for (int index = 0; index < 10001; index++) if (ComparisonGrid.shouldIncludeFrame(index, 10001)) count++;
        if (count != 12 || !ComparisonGrid.shouldIncludeFrame(0, 10001) || !ComparisonGrid.shouldIncludeFrame(10000, 10001)) {
            throw new AssertionError("Comparison sampling");
        }
        Path root = Files.createTempDirectory("glitch-source-check-");
        try {
            Path path = root.resolve("source.png");
            var image = new BufferedImage(11, 7, BufferedImage.TYPE_INT_ARGB);
            image.setRGB(2, 4, 0x7faa6655);
            RecipeExporter.writeImage(image, path);
            var original = MediaSources.openFrameSource(path, 0);
            original.frameAt(0).setRGB(2, 4, 0);
            if (original.frameAt(0).getRGB(2, 4) != 0x7faa6655) throw new AssertionError("Still ownership");
            image.setRGB(2, 4, 0xffabcdef);
            RecipeExporter.writeImage(image, path);
            var replacement = MediaSources.openFrameSource(path, 0);
            if (original.frameAt(0).getRGB(2, 4) != 0x7faa6655
                    || replacement.frameAt(0).getRGB(2, 4) != 0xffabcdef) throw new AssertionError("Independent still bindings");
            var recipe = new Recipe("source", new EffectStack(List.of()));
            var output = RecipeExporter.exportStillFrame(recipe, Map.of("source", replacement), 0, root.resolve("export"));
            var sheet = ImageIO.read(output.resolve("comparison.png").toFile());
            if (sheet.getWidth() != 640 || sheet.getHeight() != 270) throw new AssertionError("Contact sheet dimensions");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Image sources: independent still ownership, media rebinding and bounded contact sheet passed");
    }
}
