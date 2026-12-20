package org.glitchlab.app;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Scanner;
import java.util.Random;
import org.glitchlab.api.EffectContext;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.generation.*;
import org.glitchlab.api.morph.VoronoiMorph;
import org.glitchlab.api.morph.VoronoiMorphParameters;
import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.RecipeJsonCodec;
import org.glitchlab.api.stack.EffectStack;
import org.glitchlab.api.stack.EffectStackEntry;
import org.glitchlab.effects.PixelSortEffect;
import org.glitchlab.effects.PixelSortEffect.*;

/** Independent checks for the final approved block, region, registration and resolution contracts. */
public final class FinalImplementationCheck {
    /** Number of successful assertions recorded during this verification. */
    private static int assertions;

    /** Stateless test utility. */
    private FinalImplementationCheck() { }

    /** Runs reference comparisons and the new application contracts.
     * @throws IOException if a destination safety fixture cannot be created
     */
    public static void run() throws IOException {
        assertions = 0;
        verifyBlockSorting();
        verifyBlockConfiguration();
        verifyRegionSelection();
        verifyRegistration();
        verifyResolution();
        verifyStrictEnumsAndOutputSafety();
        System.out.println("FinalImplementationCheck: " + assertions + " assertions passed");
    }

    /** Compares both axes, metrics and orders against an independent stable block-list sorter. */
    private static void verifyBlockSorting() {
        var random = new Random(92731);
        var effect = new PixelSortEffect();
        for (boolean transparent : new boolean[]{false, true}) {
            var image = new BufferedImage(31, 23, BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < image.getHeight(); y++) {
                for (int x = 0; x < image.getWidth(); x++) {
                    int alpha = transparent && random.nextInt(23) == 0 ? 0 : 1 + random.nextInt(255);
                    image.setRGB(x, y, alpha << 24 | random.nextInt(1 << 24));
                }
            }
            int[] source = readPixels(image);
            for (int size : new int[]{1, 2, 3, 5, 24, Integer.MAX_VALUE}) {
                for (Axis axis : Axis.values()) for (Metric metric : Metric.values()) for (Order order : Order.values()) {
                    for (double cap : new double[]{0, .3, 1}) {
                        var parameters = new Parameters(axis, metric, order, .1, .9, cap, 1, size);
                        var output = effect.apply(image, parameters, new EffectContext(17, 1));
                        require(Arrays.equals(readPixels(output), referenceSort(image, parameters)), "block-list reference");
                        int[] sortedBefore = source.clone(); int[] sortedAfter = readPixels(output);
                        Arrays.sort(sortedBefore); Arrays.sort(sortedAfter);
                        require(Arrays.equals(sortedBefore, sortedAfter), "ARGB multiset conservation");
                        require(Arrays.equals(source, readPixels(image)), "source ownership");
                        var partial = new Parameters(axis, metric, order, 0, 1, cap, .5, size);
                        var first = effect.apply(image, partial, new EffectContext(17, 1));
                        var second = effect.apply(image, partial, new EffectContext(17, 8));
                        require(Arrays.equals(readPixels(first), readPixels(second)), "seeded time independence");
                    }
                }
            }
        }
        rejects(() -> new Parameters(Axis.HORIZONTAL, Metric.LUMA, Order.ASCENDING, 0, 1, 1, 1, 0));
    }

    /** Sorts complete blocks using lists and a conventional comparator instead of packed keys.
     * @param image immutable source fixture
     * @param parameters configuration with full run activation
     * @return independent expected packed image
     */
    private static int[] referenceSort(BufferedImage image, Parameters parameters) {
        int size = parameters.blockSizePixels();
        boolean vertical = parameters.axis() == Axis.VERTICAL;
        int length = (vertical ? image.getHeight() : image.getWidth()) / size;
        int lines = (vertical ? image.getWidth() : image.getHeight()) / size;
        int cap = (int) Math.round(length * parameters.maxRunFraction());
        int[] result = readPixels(image);
        if (cap < 2) return result;
        Comparator<int[]> comparator = Comparator.comparingDouble(block -> {
            int color = representative(block);
            return parameters.metric() == Metric.LUMA ? luma(color)
                    : Color.RGBtoHSB(color >>> 16 & 255, color >>> 8 & 255, color & 255, null)[0];
        });
        if (parameters.order() == Order.DESCENDING) comparator = comparator.reversed();
        for (int line = 0; line < lines; line++) {
            int position = 0;
            while (position < length) {
                int start = position;
                var blocks = new ArrayList<int[]>();
                while (position < length && blocks.size() < cap) {
                    int x = (vertical ? line : position) * size;
                    int y = (vertical ? position : line) * size;
                    int[] block = image.getRGB(x, y, size, size, null, 0, size);
                    int representative = representative(block);
                    if (representative == 0 || luma(representative) < parameters.minimumLuma()
                            || luma(representative) > parameters.maximumLuma()) break;
                    blocks.add(block);
                    position++;
                }
                if (blocks.isEmpty()) { position++; continue; }
                blocks.sort(comparator);
                for (int offset = 0; offset < blocks.size(); offset++) {
                    int x = (vertical ? line : start + offset) * size;
                    int y = (vertical ? start + offset : line) * size;
                    for (int row = 0; row < size; row++) {
                        System.arraycopy(blocks.get(offset), row * size, result,
                                (y + row) * image.getWidth() + x, size);
                    }
                }
            }
        }
        return result;
    }

    /** Calculates the independent mean RGB reference using a color object and floating averages.
     * @param pixels one complete block
     * @return opaque representative or transparent barrier sentinel
     */
    private static int representative(int[] pixels) {
        double red = 0, green = 0, blue = 0;
        for (int pixel : pixels) {
            Color color = new Color(pixel, true);
            if (color.getAlpha() == 0) return 0;
            red += color.getRed(); green += color.getGreen(); blue += color.getBlue();
        }
        return new Color((int) Math.round(red / pixels.length), (int) Math.round(green / pixels.length),
                (int) Math.round(blue / pixels.length)).getRGB();
    }

    /** Calculates normalized BT.601 encoded luma independently.
     * @param color representative packed RGB
     * @return normalized luma
     */
    private static double luma(int color) {
        return (299 * (color >>> 16 & 255) + 587 * (color >>> 8 & 255) + 114 * (color & 255)) / 255000.0;
    }

    /** Checks automatic limits, preferred size, fixed structure, explicit switching and JSON preservation. */
    private static void verifyBlockConfiguration() {
        var policy = EffectParameterPolicies.PIXEL_SORT;
        require(policy.sampleParameters(0, SamplingPolicy.EXACT_PREFERRED).blockSizePixels() == 1, "preferred size");
        var reached = new HashSet<Integer>();
        for (long seed = 0; seed < 256; seed++) {
            int size = policy.sampleParameters(seed, SamplingPolicy.UNIFORM).blockSizePixels();
            require(size >= 1 && size <= 2, "automatic size"); reached.add(size);
            var trajectory = policy.createParameterTrajectory(seed, List.of(0.0, 1.0, 2.0));
            int first = trajectory.keyframes().getFirst().value().blockSizePixels();
            require(trajectory.keyframes().stream().allMatch(frame -> frame.value().blockSizePixels() == first), "fixed automatic structure");
        }
        require(reached.size() == 2, "both sizes reachable");
        var first = new Parameters(Axis.HORIZONTAL, Metric.LUMA, Order.ASCENDING, 0, 1, 1, 1, 1);
        var second = new Parameters(Axis.HORIZONTAL, Metric.LUMA, Order.ASCENDING, 0, 1, 1, 1, 7);
        var trajectory = policy.createParameterTrajectory(List.of(new Keyframe<>(0, first, InterpolationMode.LINEAR),
                new Keyframe<>(1, second, InterpolationMode.HOLD)));
        require(trajectory.evaluateParametersAtTime(.49).blockSizePixels() == 1, "earlier explicit size");
        require(trajectory.evaluateParametersAtTime(.5).blockSizePixels() == 7, "later explicit size");
        require(policy.calculateActivatedParameters(second, .5).blockSizePixels() == 7, "activation preserves block size");
        var recipe = new Recipe("source", new EffectStack(List.of(new EffectStackEntry<>(Long.MIN_VALUE, 0, trajectory, EffectRegion.FULL_IMAGE))), 1, List.of());
        require(recipe.equals(RecipeJsonCodec.decodeRecipe(RecipeJsonCodec.encodeRecipe(recipe))), "block JSON round trip");
    }

    /** Verifies that both builders store the library's resolved seeded region, not a resampling request. */
    private static void verifyRegionSelection() {
        var policy = EffectParameterPolicies.SCANLINES;
        var original = new Recipe("source", new EffectStack(List.of(new EffectStackEntry<>(4, 0,
                policy.createConstantTrajectory(policy.getDefinition().createPreferredParameters()), EffectRegion.FULL_IMAGE))));
        var expected = RegionSampling.sampleRegion(policy.getDefinition(), 91, 1, 0);
        Recipe guided = new GuidedRecipeBuilder(new Scanner("4\n1\n:random\n91\n1\n0\n1\n")).finishRecipe(original, false, CLITestWorkspace.recipeFiles(new Scanner("")));
        require(guided.stack().entries().getFirst().region().equals(expected), "guided seeded region");
        Recipe advanced = new AdvancedRecipeBuilder(new Scanner("15\n1\n:random\n91\n1\n0\n0\n"), original).edit(CLITestWorkspace.recipeFiles(new Scanner("")));
        require(advanced.equals(guided), "shared region selection");
        Recipe undone = new AdvancedRecipeBuilder(new Scanner("15\n1\n:random\n91\n1\n0\n13\n0\n"), original).edit(CLITestWorkspace.recipeFiles(new Scanner("")));
        require(undone.equals(original), "region undo");
        Recipe full = new AdvancedRecipeBuilder(new Scanner("15\n1\n:full\n0\n"), advanced).edit(CLITestWorkspace.recipeFiles(new Scanner("")));
        require(full.equals(original), "full image reset");
        require(expected.bottom() - expected.top() >= new org.glitchlab.thresholds.ScanLineThresholds().minimumRegionHeight(), "scanline minimum");
    }

    /** Checks every identity, policy lookup, name uniqueness and automatic selection exclusion. */
    private static void verifyRegistration() {
        var definitions = EffectCatalog.getAllEffectDefinitions();
        var policies = EffectParameterPolicies.getAllParameterPolicies();
        require(definitions.size() == 16 && policies.size() == definitions.size(), "registration count");
        var names = new HashSet<String>();
        for (int index = 0; index < definitions.size(); index++) {
            var definition = definitions.get(index);
            require(names.add(definition.getName()), "unique effect name");
            require(policies.get(index).getDefinition() == definition, "derived identity");
            require(EffectParameterPolicies.findParameterPolicy(definition.getName()) == policies.get(index), "policy lookup");
        }
        require(EffectCatalog.getRandomEffectCandidates().size() == 14, "automatic pool count");
        require(!EffectCatalog.getRandomEffectCandidates().contains(EffectCatalog.VORONOI_MORPH)
                && !EffectCatalog.getRandomEffectCandidates().contains(EffectCatalog.WAVE_DISTORTION), "manual exclusions");
    }

    /** Uses a prepared plan repeatedly at multiple aspect-preserving dimensions. */
    private static void verifyResolution() {
        var source = new BufferedImage(12, 8, BufferedImage.TYPE_INT_ARGB);
        var target = new BufferedImage(12, 8, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 8; y++) for (int x = 0; x < 12; x++) {
            source.setRGB(x, y, new Color(x * 20, y * 30, 100).getRGB());
            target.setRGB(x, y, new Color(220 - x * 20, 200 - y * 20, 100).getRGB());
        }
        var settings = new VoronoiMorphParameters(48, VoronoiMorphParameters.Fit.STRETCH,
                VoronoiMorphParameters.Strategy.HYBRID, 0, 0, 1, 1.5, .6);
        var plan = VoronoiMorph.prepareMorphPlan(source, target, settings, 7);
        int[] permutation = plan.copySourceIndicesByTarget();
        for (double progress : new double[]{0, .13, .5, .9, 1}) {
            var original = plan.renderAtProgress(progress);
            require(Arrays.equals(readPixels(original), readPixels(plan.renderAtProgress(progress, 12, 8))), "explicit default parity");
            for (int[] dimensions : new int[][]{{3,2},{9,6},{18,12},{24,16},{99,66}}) {
                var first = plan.renderAtProgress(progress, dimensions[0], dimensions[1]);
                var second = plan.renderAtProgress(progress, dimensions[0], dimensions[1]);
                require(first.getWidth() == dimensions[0] && first.getHeight() == dimensions[1], "requested dimensions");
                require(Arrays.equals(readPixels(first), readPixels(second)), "resolution determinism");
            }
        }
        require(Arrays.equals(permutation, plan.copySourceIndicesByTarget()), "prepared assignment unchanged");
        rejects(() -> plan.renderAtProgress(.5, 13, 8));
        rejects(() -> plan.renderAtProgress(.5, 120000, 80000));
        rejects(() -> plan.renderAtProgress(.5, 0, 0));
    }

    /** Rejects whitespace-altered enum identifiers and protects unselected project/input directories.
     * @throws IOException if a filesystem fixture fails
     */
    private static void verifyStrictEnumsAndOutputSafety() throws IOException {
        var policy = EffectParameterPolicies.PIXEL_SORT;
        var recipe = new Recipe("source", new EffectStack(List.of(new EffectStackEntry<>(2, 0,
                policy.createConstantTrajectory(policy.getDefinition().createPreferredParameters()), EffectRegion.FULL_IMAGE))));
        String json = RecipeJsonCodec.encodeRecipe(recipe);
        rejects(() -> RecipeJsonCodec.decodeRecipe(json.replace("\"HORIZONTAL\"", "\" HORIZONTAL \"")));
        rejects(() -> RecipeJsonCodec.decodeRecipe(json.replace("\"HOLD\"", "\" HOLD \"")));
        Path workspace = Files.createTempDirectory("glitch-final-safety-");
        try {
            Path project = Files.createDirectory(workspace.resolve("another-project"));
            Path pom = Files.writeString(project.resolve("pom.xml"), "preserve");
            rejectOutput(project, List.of());
            require(Files.exists(pom), "external project preserved");
            Path cli = Files.createDirectory(workspace.resolve("cli"));
            Path input = Files.createDirectories(cli.resolve("input/nested"));
            Path original = Files.writeString(input.resolve("recipe.json"), "preserve");
            require(OutputWorkspace.resolveInputPath(cli, "nested/recipe.json").equals(original.toRealPath()), "nested input resolution");
            try {
                OutputWorkspace.resolveInputPath(cli, "../outside");
                throw new AssertionError("Relative input escaped input/");
            } catch (IOException expected) { assertions++; }
            Path output = OutputWorkspace.prepareCLIOutputDirectory(cli, List.of(original));
            Files.writeString(output.resolve("old.txt"), "replace");
            OutputWorkspace.prepareCLIOutputDirectory(cli, List.of(original));
            require(!Files.exists(output.resolve("old.txt")) && Files.exists(original), "automatic replacement preserves input");
            // Explicit application destinations need not follow CLI directory names.
            Path alternate = workspace.resolve("custom-render");
            OutputWorkspace.prepareOutputDirectory(alternate, true, List.of(original));
            require(Files.isDirectory(alternate), "explicit destination independent of CLI");
            Path media = Files.createDirectory(workspace.resolve("media"));
            rejectOutput(media.resolve("new-output"), List.of(media));
            require(!Files.exists(media.resolve("new-output")), "unsafe output not created");
        } finally {
            try (var paths = Files.walk(workspace)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    /** Requires an unsafe output choice to fail before deletion or creation.
     * @param path requested destination
     * @param inputs selected input paths
     * @throws IOException if the fixture cannot be inspected
     */
    private static void rejectOutput(Path path, List<Path> inputs) throws IOException {
        try { OutputWorkspace.prepareOutputDirectory(path, true, inputs); }
        catch (IOException | IllegalArgumentException expected) { assertions++; return; }
        throw new AssertionError("Unsafe output was accepted: " + path);
    }

    /** Reads an independently owned packed image array.
     * @param image image to inspect
     * @return row-major ARGB pixels
     */
    private static int[] readPixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    /** Records a required test condition.
     * @param condition evaluated assertion
     * @param message diagnostic label
     */
    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        assertions++;
    }

    /** Asserts a rejected invalid configuration.
     * @param action operation expected to throw
     */
    private static void rejects(Runnable action) {
        try { action.run(); } catch (IllegalArgumentException expected) { assertions++; return; }
        throw new AssertionError("Invalid configuration accepted");
    }

    /** Generates a reproducible labeled comparison using synthetic, unlicensed-by-third-parties pixels.
     * @param args output PNG path
     * @throws IOException if the comparison cannot be written
     */
    public static void main(String[] args) throws IOException {
        var source = new BufferedImage(321, 241, BufferedImage.TYPE_INT_ARGB);
        var random = new Random(283);
        for (int y = 0; y < source.getHeight(); y++) for (int x = 0; x < source.getWidth(); x++) {
            int value = (int) (90 + 65 * Math.sin(x * .047 + y * .026) + 45 * Math.cos(y * .081));
            int jitter = random.nextInt(25) - 12;
            int red = Math.clamp(value + jitter + x / 6, 0, 255);
            int green = Math.clamp(value + jitter + y / 4, 0, 255);
            int blue = Math.clamp(230 - value + jitter, 0, 255);
            source.setRGB(x, y, new Color(red, green, blue).getRGB());
        }
        Graphics2D graphics = source.createGraphics();
        graphics.setColor(new Color(245, 205, 60)); graphics.fillOval(45, 40, 120, 120);
        graphics.setColor(new Color(38, 49, 100)); graphics.fillRect(180, 25, 100, 170);
        graphics.setColor(new Color(235, 234, 210)); graphics.fillRect(200, 65, 55, 65);
        graphics.dispose();
        var grid = new ComparisonGrid(); grid.add("Original synthetic fixture", source);
        var effect = new PixelSortEffect();
        for (int size : new int[]{1, 2, 4, 8}) {
            var parameters = new Parameters(Axis.HORIZONTAL, Metric.LUMA, Order.ASCENDING, .15, .85, .6, 1, size);
            grid.add(size + " x " + size + " blocks | horizontal luma", effect.apply(source, parameters, new EffectContext(17, 0)));
        }
        grid.write(Path.of(args[0]));
    }
}
