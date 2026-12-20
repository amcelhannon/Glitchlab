package org.glitchlab.app;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.generation.ActivationCurve;
import org.glitchlab.api.generation.EffectCatalog;
import org.glitchlab.api.generation.EffectParameterPolicies;
import org.glitchlab.api.generation.InterpolationMode;
import org.glitchlab.api.generation.Keyframe;
import org.glitchlab.api.generation.SamplingPolicy;
import org.glitchlab.api.generation.SamplingOptions;
import org.glitchlab.api.generation.EffectParameterPolicy;
import org.glitchlab.api.morph.VoronoiMorphEffect;
import org.glitchlab.api.morph.VoronoiMorphParameters;
import org.glitchlab.api.recipe.FrameSource;
import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.RecipeJsonCodec;
import org.glitchlab.api.recipe.RecipeRenderer;
import org.glitchlab.api.stack.EffectStack;
import org.glitchlab.api.stack.EffectStackEntry;
import org.glitchlab.effects.VHSRollEffect;

/** Exercises the actual interactive typed-recipe editing path using temporary files. */
public final class AdvancedRecipeBuilderCheck {
    /** Prevents instantiation of this stateless regression check. */
    private AdvancedRecipeBuilderCheck() { }

    /** Runs the editor regression tests and removes their temporary workspace.
     * @throws Exception if a test file, render or console operation fails
     */
    public static void run() throws Exception {
        Path workspace = Files.createTempDirectory("glitch-recipe-editor-");
        try {
            verifyAllEffectPrompts(workspace);
            verifyLoadedRecipeEditing(workspace);
            verifyRegionEditing(workspace);
            verifyInspectionAndDefaultSeeds(workspace);
            verifyGeneratedOccurrences(workspace);
            verifyRegenerationAndHistory(workspace);
            verifyLibraryRegeneration();
            verifyExplicitKeyframeEditing(workspace);
            verifyMorphEditingAndRemoval(workspace);
            verifyInvalidEditsAndPreview(workspace);
            verifyMovingMediaPreview(workspace);
        } finally {
            try (var paths = Files.walk(workspace)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Typed recipe editor: 16 effect prompts, inspection, seed defaults, mixed timing, generation, regeneration, history, JSON editing, invalid edits and pixel preview passed");
    }

    /** Adds all ordinary effects and a manually configured morph through the real menu.
     * @param workspace temporary output directory
     * @throws Exception if recipe output cannot be read
     */
    private static void verifyAllEffectPrompts(Path workspace) throws Exception {
        Path saved = workspace.resolve("all-effects.json");
        var commands = new StringBuilder();
        for (var parameterPolicy : ReviewCheck.ordinaryPolicies()) {
            commands.append("2\n").append(parameterPolicy.getName()).append('\n');
            // One default parameter keyframe, then seed, offset, start, region and activation defaults.
            commands.append("\n".repeat(4)); // count, time, parameters, transition
            commands.append("\n".repeat(5)); // seed, offset, start, region, activation
        }
        commands.append("2\nVoronoiMorph\n");
        // One compact preparation answer, four reference values, four trajectory values, five occurrence values.
        commands.append("\n"); // compact physical preparation defaults
        commands.append("\n".repeat(4)); // references
        commands.append("\n".repeat(4)); // progress count, time, value, transition
        commands.append("\n".repeat(5)); // occurrence settings
        commands.append("9\n").append(saved).append("\n0\n");
        String output = runEditor(commands.toString());
        assertCondition(!output.contains("Error:"), "All default effect prompts should succeed: " + output);
        Recipe recipe = readRecipe(saved);
        assertCondition(recipe.stack().entries().size() == 16, "All sixteen effects must be added");
        for (int index = 0; index < ReviewCheck.ordinaryPolicies().size(); index++) {
            var parameterPolicy = ReviewCheck.ordinaryPolicies().get(index);
            var entry = recipe.stack().entries().get(index);
            assertCondition(entry.trajectory().parameterPolicy() == parameterPolicy, "Wrong policy for " + parameterPolicy);
            assertCondition(entry.trajectory().keyframes().getFirst().value().equals(
                    parameterPolicy.sampleParameters(0, SamplingPolicy.EXACT_PREFERRED)), "Wrong manual defaults for " + parameterPolicy);
        }
        var morph = recipe.stack().entries().getLast();
        assertCondition(morph.trajectory().parameterPolicy() == EffectParameterPolicies.VORONOI_MORPH,
                "Morph must be typed, not stored as a manifest");
    }

    /** Edits only the seed of an arbitrary loaded trajectory, then changes stack order.
     * @param workspace temporary output directory
     * @throws Exception if the original or edited recipe cannot be saved or read
     */
    private static void verifyLoadedRecipeEditing(Path workspace) throws Exception {
        Recipe original = createMixedRecipe();
        Path source = workspace.resolve("original.json");
        Path edited = workspace.resolve("edited.json");
        Files.writeString(source, RecipeJsonCodec.encodeRecipe(original));
        String output = runEditor(String.join("\n",
                "7", source.toString(), // load
                "3", "1", "", "n", // edit first, keep type and trajectory
                Long.toString(Long.MAX_VALUE), "", "", "", "n", // change seed only
                "5", "1", "2", // reorder
                "9", edited.toString(), "0", "")); // save and quit
        assertCondition(!output.contains("Error:"), "Seed and order edits should succeed: " + output);
        var first = original.stack().entries().getFirst();
        var updated = new EffectStackEntry<>(Long.MAX_VALUE, first.rendererTimeOffsetSeconds(), first.trajectory(),
                first.region(), first.startTimeSeconds(), first.activation());
        var expected = new Recipe(original.sourceId(), new EffectStack(List.of(original.stack().entries().getLast(), updated)),
                original.durationSeconds(), original.sourcePauses());
        assertCondition(expected.equals(readRecipe(edited)), "An unrelated edit lost typed settings or schedule");
    }

    /** Exercises compact partial region edits, individual prompts and rejected edits.
     * Invalid regions must preserve both the active recipe and its redo branch.
     * @param workspace temporary output directory
     * @throws Exception if recipe snapshots cannot be read or written
     */
    private static void verifyRegionEditing(Path workspace) throws Exception {
        Recipe original = createMixedRecipe();
        Path source = Files.writeString(workspace.resolve("region-source.json"),
                RecipeJsonCodec.encodeRecipe(original));
        Path partial = workspace.resolve("region-partial.json");
        Path individual = workspace.resolve("region-individual.json");
        Path rejected = workspace.resolve("region-rejected.json");
        Path redone = workspace.resolve("region-redone.json");
        String output = runEditor(String.join("\n",
                "7", source.toString(),
                "3", "1", "", "n", "", "", "", ".3,,,.7", "n", // partial compact input
                "9", partial.toString(),
                "3", "1", "", "n", "", "", "", ":fields", "", ".4", ".8", "", "n",
                "9", individual.toString(),
                "13", // undo individual edit
                "3", "1", "", "n", "", "", "", ".9,.2,.1,.8", // reversed edges
                "3", "1", "", "n", "", "", "", "-1,.2,.9,.8", // outside image
                "3", "1", "", "n", "", "", "", "NaN,.2,.9,.8", // nonfinite edge
                "3", "1", "", "n", "", "", "", "0,1", // incorrect component count
                "9", rejected.toString(),
                "14", "9", redone.toString(), "0", ""));
        var previous = original.stack().entries().getFirst();
        var partialEntry = new EffectStackEntry<>(previous.seed(), previous.rendererTimeOffsetSeconds(),
                previous.trajectory(), new EffectRegion(.3, .2, .9, .7), previous.startTimeSeconds(), previous.activation());
        var individualEntry = new EffectStackEntry<>(previous.seed(), previous.rendererTimeOffsetSeconds(),
                previous.trajectory(), new EffectRegion(.3, .4, .8, .7), previous.startTimeSeconds(), previous.activation());
        var expectedPartial = new Recipe(original.sourceId(),
                new EffectStack(List.of(partialEntry, original.stack().entries().getLast())),
                original.durationSeconds(), original.sourcePauses());
        var expectedIndividual = new Recipe(original.sourceId(),
                new EffectStack(List.of(individualEntry, original.stack().entries().getLast())),
                original.durationSeconds(), original.sourcePauses());
        assertCondition(expectedPartial.equals(readRecipe(partial)), "Partial region edit changed unrelated settings");
        assertCondition(expectedIndividual.equals(readRecipe(individual)), "Individual region prompts changed unrelated settings");
        assertCondition(output.split("Error:", -1).length == 5, "Expected four rejected region edits: " + output);
        assertCondition(expectedPartial.equals(readRecipe(rejected)), "Invalid region edit changed the recipe");
        assertCondition(expectedIndividual.equals(readRecipe(redone)), "Invalid region edit discarded redo history");
        assertCondition(output.contains("normalized image edges"), "Region prompt must explain normalized coordinates");
        System.out.println("Region editing: 6 assertions passed (partial, individual, rejection, history and guidance)");
    }

    /** Verifies that inspection is read-only and the suggested seed becomes a stored setting.
     * @param workspace temporary output directory
     * @throws Exception if reading or writing a recipe fails
     */
    private static void verifyInspectionAndDefaultSeeds(Path workspace) throws Exception {
        Path saved = workspace.resolve("inspected.json");
        String output = runEditor(String.join("\n",
                "2", "ScanLines", "", "", "", "", "", "", "", "", "", // all add defaults
                "3", "1", "", "n", "", "", "", "", "n", // keep existing settings
                "10", // inspect without editing
                "9", saved.toString(), "0", ""));
        assertCondition(!output.contains("Error:"), "Inspection and default seed prompts should succeed: " + output);
        Recipe recipe = readRecipe(saved);
        var seedPrompts = Pattern.compile("Renderer seed \\[(-?\\d+)\\]").matcher(output);
        assertCondition(seedPrompts.find(), "Missing new occurrence seed suggestion");
        long suggestedSeed = Long.parseLong(seedPrompts.group(1));
        assertCondition(seedPrompts.find(), "Missing edit seed suggestion");
        assertCondition(Long.parseLong(seedPrompts.group(1)) == suggestedSeed,
                "Editing must suggest the existing seed, not draw another");
        assertCondition(recipe.stack().entries().getFirst().seed() == suggestedSeed,
                "Accepting the default must persist the suggested seed");
        assertCondition(output.contains(RecipeJsonCodec.encodeRecipe(recipe)),
                "Inspection must display the complete saved configuration");
    }

    /**
     * Exercises explicit preferred generation for every ordinary effect, including Wave,
     * then checks random effect selection and an animated seeded parameter draw.
     * @param workspace temporary output directory
     * @throws Exception if the generated recipe cannot be read or written
     */
    private static void verifyGeneratedOccurrences(Path workspace) throws Exception {
        Path destination = workspace.resolve("generated-effects.json");
        var commands = new StringBuilder();
        for (var parameterPolicy : ReviewCheck.ordinaryPolicies()) {
            commands.append(String.join("\n", "11", parameterPolicy.getName(), "EXACT_PREFERRED",
                    "1", "0", // one generated parameter keyframe at local time zero
                    "17", "0", "0", "", "n", "")); // renderer seed, offset, start, region, activation
        }
        commands.append(String.join("\n", "11", "RANDOM", "-123", // effect selection seed
                "UNIFORM", "-456", "3", "0", ".5", "2", "SMOOTH", // sampling and keyframes
                "-789", ".25", ".5", ".1,.2,.9,.8", "n", ""));
        commands.append(String.join("\n", "9", destination.toString(), "0", ""));
        String output = runEditor(commands.toString());
        assertCondition(!output.contains("Error:"), "Generated effect prompts failed: " + output);
        var entries = readRecipe(destination).stack().entries();
        assertCondition(entries.size() == ReviewCheck.ordinaryPolicies().size() + 1,
                "Each generation must append exactly one occurrence");
        var ordinaryPolicies = ReviewCheck.ordinaryPolicies();
        for (int index = 0; index < ordinaryPolicies.size(); index++) {
            var parameterPolicy = ordinaryPolicies.get(index);
            var entry = entries.get(index);
            assertCondition(entry.trajectory().equals(parameterPolicy.createParameterTrajectory(0,
                    SamplingPolicy.EXACT_PREFERRED, List.of(0.0), InterpolationMode.HOLD)),
                    "Preferred generation disagrees with the API for " + parameterPolicy);
            assertCondition(entry.seed() == 17, "Renderer seed must be independent of sampling");
        }
        var selected = EffectCatalog.selectRandomEffect(-123);
        var policy = EffectParameterPolicies.getAllParameterPolicies().stream()
                .filter(candidate -> candidate.getDefinition() == selected).findFirst().orElseThrow();
        var expected = new EffectStackEntry<>(-789, .25, policy.createParameterTrajectory(-456,
                SamplingPolicy.UNIFORM, List.of(0.0, .5, 2.0), InterpolationMode.SMOOTH),
                new EffectRegion(.1, .2, .9, .8), .5, ActivationCurve.FULL_ACTIVATION);
        assertCondition(expected.equals(entries.getLast()), "Random selection or seeded generation differs from the API");
        assertCondition(output.contains("Selected " + policy.getName()), "Selected effect should be reported");
    }

    /**
     * Regenerates a loaded ordinary occurrence without losing its mixed interval modes,
     * then checks history across rejected edits, inspection, no-op edits and a new branch.
     * @param workspace temporary output directory
     * @throws Exception if recipe snapshots cannot be read or written
     */
    private static void verifyRegenerationAndHistory(Path workspace) throws Exception {
        Recipe original = createMixedRecipe();
        Path source = Files.writeString(workspace.resolve("history-source.json"), RecipeJsonCodec.encodeRecipe(original));
        Path generated = workspace.resolve("history-generated.json");
        Path undone = workspace.resolve("history-undone.json");
        Path redone = workspace.resolve("history-redone.json");
        Path branched = workspace.resolve("history-branched.json");
        Path empty = workspace.resolve("history-empty.json");
        Path restored = workspace.resolve("history-restored.json");
        String output = runEditor(String.join("\n",
                "13", "14", // empty history is harmless
                "7", source.toString(), // load is a single edit
                "13", "9", empty.toString(), // undo load
                "14", "9", restored.toString(), // redo load
                "12", "1", "UNIFORM", "-567", // regenerate ordinary occurrence only
                "9", generated.toString(),
                "12", "2", // reject automatic morph regeneration
                "13", "9", undone.toString(), // undo regeneration
                "10", // inspect without changing history
                "4", "99", // failed edit must not clear redo
                "1", "", "", "", "", "", // no-op schedule edit must not clear redo
                "14", "9", redone.toString(), // redo the exact resolved regeneration
                "13", "4", "1", // undo, then create a different branch
                "14", "9", branched.toString(), // redo now unavailable
                "0", ""));
        assertCondition(output.split("Error:", -1).length == 3,
                "Only morph regeneration and invalid removal should fail: " + output);
        assertCondition(readRecipe(empty).equals(new Recipe("source", new EffectStack())),
                "Undoing load must restore the initial recipe");
        assertCondition(readRecipe(restored).equals(original), "Redoing load must restore the full loaded recipe");
        var prior = original.stack().entries().getFirst();
        var previousKeyframes = prior.trajectory().keyframes();
        var policy = EffectParameterPolicies.VHS_ROLL;
        var generatedTrajectory = policy.createParameterTrajectory(-567, SamplingPolicy.UNIFORM,
                previousKeyframes.stream().map(Keyframe::seconds).toList(), InterpolationMode.HOLD);
        var expectedTrajectory = policy.createParameterTrajectory(List.of(
                new Keyframe<>(0, generatedTrajectory.keyframes().get(0).value(), InterpolationMode.LINEAR),
                new Keyframe<>(1, generatedTrajectory.keyframes().get(1).value(), InterpolationMode.SMOOTH),
                new Keyframe<>(2, generatedTrajectory.keyframes().get(2).value(), InterpolationMode.HOLD)));
        var replacement = new EffectStackEntry<>(prior.seed(), prior.rendererTimeOffsetSeconds(), expectedTrajectory,
                prior.region(), prior.startTimeSeconds(), prior.activation());
        var expected = new Recipe(original.sourceId(),
                new EffectStack(List.of(replacement, original.stack().entries().getLast())),
                original.durationSeconds(), original.sourcePauses());
        assertCondition(!expected.equals(original), "Fixture must exercise an actual regeneration");
        assertCondition(expected.equals(readRecipe(generated)), "Regeneration changed unrelated configuration");
        assertCondition(original.equals(readRecipe(undone)), "Undo did not restore original parameters and seeds");
        assertCondition(expected.equals(readRecipe(redone)), "Redo resampled or lost the resolved generation");
        var branch = new Recipe(original.sourceId(), new EffectStack(List.of(original.stack().entries().getLast())),
                original.durationSeconds(), original.sourcePauses());
        assertCondition(branch.equals(readRecipe(branched)), "A new edit must invalidate the abandoned redo branch");
        assertCondition(output.contains("Nothing to undo") && output.contains("Nothing to redo"),
                "Empty history should be reported without errors");
    }

    /**
     * Checks library regeneration independently of the console, using the previous
     * generation-then-replace algorithm as the reference for every ordinary policy.
     */
    private static void verifyLibraryRegeneration() {
        for (var policy : EffectParameterPolicies.getAllParameterPolicies()) {
            assertCondition(EffectParameterPolicies.findParameterPolicy(policy.getName()) == policy,
                    "Lookup must return the authoritative policy instance");
            if (!policy.getDefinition().requiresPreparation()) {
                verifyPolicyRegeneration(policy);
            }
        }
        var morph = createMixedRecipe().stack().entries().getLast();
        try {
            morph.regenerateParameters(0, SamplingOptions.defaults());
            throw new AssertionError("Automatic morph regeneration must reject manual-only parameters");
        } catch (IllegalArgumentException expected) {
            // Manual-only definitions cannot provide automatic targets.
        }
        System.out.println("Library regeneration: all 16 lookups and 15 ordinary policies verified");
    }

    /**
     * Compares the public occurrence operation with the previous two-stage algorithm.
     * Includes exact, weighted and uniform sampling, signed seeds and mixed modes.
     * @param <P> concrete effect parameter type
     * @param policy ordinary built-in parameter policy
     */
    private static <P> void verifyPolicyRegeneration(EffectParameterPolicy<P> policy) {
        var originalParameters = policy.sampleParameters(42, SamplingPolicy.UNIFORM);
        var previous = policy.createParameterTrajectory(List.of(
                new Keyframe<>(0.25, originalParameters, InterpolationMode.LINEAR),
                new Keyframe<>(1.5, originalParameters, InterpolationMode.SMOOTH),
                new Keyframe<>(3, originalParameters, InterpolationMode.HOLD)));
        var entry = new EffectStackEntry<>(Long.MIN_VALUE, 0.5, previous,
                EffectRegion.FULL_IMAGE, 2, ActivationCurve.FULL_ACTIVATION);
        for (var samplingPolicy : SamplingPolicy.values()) {
            var options = new SamplingOptions(samplingPolicy);
            for (long seed : new long[]{Long.MIN_VALUE, -567, 0, Long.MAX_VALUE}) {
                var generatedTrajectory = policy.createParameterTrajectory(seed, options,
                        previous.keyframes().stream().map(Keyframe::seconds).toList(), InterpolationMode.HOLD);
                var expectedKeyframes = new java.util.ArrayList<Keyframe<P>>();
                for (int index = 0; index < previous.keyframes().size(); index++) {
                    var previousKeyframe = previous.keyframes().get(index);
                    expectedKeyframes.add(new Keyframe<>(previousKeyframe.seconds(),
                            generatedTrajectory.keyframes().get(index).value(), previousKeyframe.transitionModeToNext()));
                }
                var expected = new EffectStackEntry<>(entry.seed(), entry.rendererTimeOffsetSeconds(),
                        policy.createParameterTrajectory(expectedKeyframes), entry.region(),
                        entry.startTimeSeconds(), entry.activation());
                assertCondition(entry.regenerateParameters(seed, options).equals(expected),
                        policy.getName() + " regeneration changed generation or occurrence settings");
                assertCondition(policy.regenerateParameterTrajectory(previous, seed, options).equals(expected.trajectory()),
                        policy.getName() + " trajectory regeneration differs from reference");
            }
        }
        assertCondition(entry.trajectory().equals(previous), "Regeneration must not mutate the original occurrence");
    }

    /** Configures mixed interpolation, native activation, explicit timing and pauses without a manifest.
     * @param workspace temporary output directory
     * @throws Exception if edited JSON cannot be read
     */
    private static void verifyExplicitKeyframeEditing(Path workspace) throws Exception {
        Path destination = workspace.resolve("manual.json");
        String output = runEditor(String.join("\n",
                "1", "clip", "3", "1", ".5", "1", // source schedule
                "2", "VHSRoll", "3", // add three parameter keyframes
                "0", ".3,.1,2,SHARP", "LINEAR",
                "1", ".3,.1,-1,SHARP", "SMOOTH", "2", ".3,.1,0,SHARP", "HOLD",
                Long.toString(Long.MIN_VALUE), ".125", ".25", ".1,.2,.9,.8", // occurrence settings
                "y", "2", // two activation keyframes
                "0", "0", "LINEAR",
                "1", "1", "HOLD",
                "9", destination.toString(), "0", ""));
        assertCondition(!output.contains("Error:"), "Explicit keyframe prompts should succeed: " + output);
        var trajectory = EffectParameterPolicies.VHS_ROLL.createParameterTrajectory(List.of(
                new Keyframe<>(0, new VHSRollEffect.Parameters(.3,.1,2,VHSRollEffect.EdgeShape.SHARP), InterpolationMode.LINEAR),
                new Keyframe<>(1, new VHSRollEffect.Parameters(.3,.1,-1,VHSRollEffect.EdgeShape.SHARP), InterpolationMode.SMOOTH),
                new Keyframe<>(2, new VHSRollEffect.Parameters(.3,.1,0,VHSRollEffect.EdgeShape.SHARP), InterpolationMode.HOLD)));
        var activation = new ActivationCurve(List.of(new Keyframe<>(0, 0.0, InterpolationMode.LINEAR),
                new Keyframe<>(1, 1.0, InterpolationMode.HOLD)));
        var entry = new EffectStackEntry<>(Long.MIN_VALUE, .125, trajectory,
                new EffectRegion(.1, .2, .9, .8), .25, activation);
        var expected = new Recipe("clip", new EffectStack(List.of(entry)), 3,
                List.of(new Recipe.SourcePause(.5, 1)));
        assertCondition(expected.equals(readRecipe(destination)), "Manual clock, parameters or interpolation were lost");
    }

    /** Edits a loaded morph using one shared preparation configuration, then removes
     * an ordinary occurrence without altering the remaining morph or recipe schedule.
     * @param workspace temporary output directory
     * @throws Exception if a recipe cannot be read or written
     */
    private static void verifyMorphEditingAndRemoval(Path workspace) throws Exception {
        Recipe original = createMixedRecipe();
        Path source = Files.writeString(workspace.resolve("morph-edit-source.json"),
                RecipeJsonCodec.encodeRecipe(original));
        Path destination = workspace.resolve("morph-edit-result.json");
        var commands = new StringBuilder("7\n").append(source).append("\n3\n2\n\ny\n");
        // Keep the physical preparation record and four reference settings, then keep two keys.
        commands.append("\n"); // compact physical preparation defaults
        commands.append("\n".repeat(4)); // references
        commands.append('\n'); // keep keyframe count
        commands.append("\n\n\n"); // first keyframe unchanged
        commands.append("\n.75\n\n"); // second keyframe: change only progress
        // Keep clocks, seed, region and activation. Remove the ordinary entry.
        commands.append("\n".repeat(5)).append("4\n1\n9\n").append(destination).append("\n0\n");
        String output = runEditor(commands.toString());
        assertCondition(!output.contains("Error:"), "Morph editing should succeed: " + output);
        var previous = original.stack().entries().getLast();
        var first = (VoronoiMorphEffect.Parameters) previous.trajectory().keyframes().getFirst().value();
        var trajectory = EffectParameterPolicies.VORONOI_MORPH.createParameterTrajectory(List.of(
                new Keyframe<>(0, first, InterpolationMode.LINEAR),
                new Keyframe<>(2, new VoronoiMorphEffect.Parameters(first.configuration(), .75), InterpolationMode.HOLD)));
        var morph = new EffectStackEntry<>(previous.seed(), previous.rendererTimeOffsetSeconds(), trajectory,
                previous.region(), previous.startTimeSeconds(), previous.activation());
        var expected = new Recipe(original.sourceId(), new EffectStack(List.of(morph)),
                original.durationSeconds(), original.sourcePauses());
        assertCondition(expected.equals(readRecipe(destination)), "Morph editing lost configuration or schedule");
    }

    /** Verifies failed edits are non-destructive and normal-time preview matches the API.
     * @param workspace temporary output directory
     * @throws Exception if input, output or image comparison fails
     */
    private static void verifyInvalidEditsAndPreview(Path workspace) throws Exception {
        Recipe original = createMixedRecipe();
        Path source = workspace.resolve("preview-recipe.json");
        Path saved = workspace.resolve("after-rejection.json");
        Path malformed = Files.writeString(workspace.resolve("invalid.json"), "{invalid");
        Files.writeString(source, RecipeJsonCodec.encodeRecipe(original));
        var input = createImage(16, 12, 1);
        var target = createImage(16, 12, 3);
        Path inputPath = workspace.resolve("source.png");
        Path targetPath = workspace.resolve("target.png");
        ImageIO.write(input, "png", inputPath.toFile());
        ImageIO.write(target, "png", targetPath.toFile());
        String output = runEditor(String.join("\n",
                "7", source.toString(), // load valid recipe
                "7", malformed.toString(), // reject malformed JSON
                "4", "99", // reject invalid index
                "1", "", "-1", "0", // reject invalid duration
                "9", saved.toString(), // save unchanged recipe
                "9", saved.toString(), // reject overwrite
                "0", ""));
        assertCondition(output.split("Error:", -1).length == 5, "Expected four rejected operations: " + output);
        assertCondition(original.equals(readRecipe(saved)), "Rejected operation changed the active recipe");
        var expected = RecipeRenderer.prepareRecipe(original, Map.of("source", FrameSource.fromStillImage(input),
                "target", FrameSource.fromStillImage(target))).renderFrameAtTime(1.25);
        Path previewDirectory = workspace.resolve("preview-output");
        String previewConsole = CLITestWorkspace.runApplication(previewDirectory, String.join("\n", "7", saved.toString(), "1", "1",
                inputPath.toString(), targetPath.toString(), "1.25", "n", ""));
        assertCondition(!previewConsole.contains("Error:"), "Main preview failed: " + previewConsole);
        var actual = ImageIO.read(previewDirectory.resolve("frame-000000.png").toFile());
        assertCondition(Arrays.equals(readARGBPixels(expected), readARGBPixels(actual)),
                "Preview must use normal recipe output time rather than a parameter sweep");
    }

    /** Verifies actual CLI binding of two independent moving sequences and a nonzero target time.
     * @param workspace temporary output directory
     * @throws Exception if media, recipe or console access fails
     */
    private static void verifyMovingMediaPreview(Path workspace) throws Exception {
        Recipe original = createMixedRecipe();
        var originalEntries = original.stack().entries();
        var originalMorph = (VoronoiMorphEffect.Parameters) originalEntries.get(1).trajectory().keyframes().getFirst().value();
        var reference = originalMorph.configuration();
        var configuration = new VoronoiMorphEffect.MorphConfiguration(reference.preparation(), "target", .5, .5,
                VoronoiMorphEffect.ContentMode.LIVE_MAPPING);
        var trajectory = EffectParameterPolicies.VORONOI_MORPH.createParameterTrajectory(List.of(
                new Keyframe<>(0, new VoronoiMorphEffect.Parameters(configuration, 0), InterpolationMode.LINEAR),
                new Keyframe<>(2, new VoronoiMorphEffect.Parameters(configuration, 1), InterpolationMode.HOLD)));
        var morph = new EffectStackEntry<>(7, 0, trajectory, EffectRegion.FULL_IMAGE);
        Recipe recipe = new Recipe("source", new EffectStack(List.of(originalEntries.getFirst(), morph)),
                3, original.sourcePauses());
        Path main = Files.createDirectory(workspace.resolve("main-sequence"));
        Path target = Files.createDirectory(workspace.resolve("target-sequence"));
        for (int index = 0; index < 6; index++) {
            ImageIO.write(createImage(16, 12, index + 1), "png", main.resolve("%02d.png".formatted(index)).toFile());
            ImageIO.write(createImage(16, 12, index + 20), "png", target.resolve("%02d.png".formatted(index)).toFile());
        }
        Path recipePath = Files.writeString(workspace.resolve("moving-recipe.json"), RecipeJsonCodec.encodeRecipe(recipe));
        Path previewDirectory = workspace.resolve("moving-preview");
        String output = CLITestWorkspace.runApplication(previewDirectory, String.join("\n",
                "7", recipePath.toString(), "1", "1", // load and accept recipe, select still frame
                main.toString(), "2", target.toString(), "2", "1.25", "n", ""));
        assertCondition(!output.contains("Error:"), "Moving preview failed: " + output);
        var expected = RecipeRenderer.prepareRecipe(recipe, Map.of(
                "source", MediaSources.openFrameSource(main, 2),
                "target", MediaSources.openFrameSource(target, 2))).renderFrameAtTime(1.25);
        assertCondition(Arrays.equals(readARGBPixels(expected), readARGBPixels(ImageIO.read(previewDirectory.resolve("frame-000000.png").toFile()))),
                "Moving source/target preview differs from direct recipe rendering");
    }

    /** Builds a mixed ordinary/prepared recipe with nondefault timing and settings.
     * @return immutable deterministic test recipe
     */
    private static Recipe createMixedRecipe() {
        var trajectory = EffectParameterPolicies.VHS_ROLL.createParameterTrajectory(List.of(
                new Keyframe<>(0, new VHSRollEffect.Parameters(.3, .1, 2, VHSRollEffect.EdgeShape.SHARP), InterpolationMode.LINEAR),
                new Keyframe<>(1, new VHSRollEffect.Parameters(.3, .1, -1, VHSRollEffect.EdgeShape.SHARP), InterpolationMode.SMOOTH),
                new Keyframe<>(2, new VHSRollEffect.Parameters(.3, .1, 0, VHSRollEffect.EdgeShape.SHARP), InterpolationMode.HOLD)));
        var ordinary = new EffectStackEntry<>(Long.MIN_VALUE, .125, trajectory, new EffectRegion(.1,.2,.9,.8), .25,
                ActivationCurve.createFadeIn(0, 1));
        var configuration = new VoronoiMorphEffect.MorphConfiguration(new VoronoiMorphParameters(48,
                VoronoiMorphParameters.Fit.CENTER_CROP, VoronoiMorphParameters.Strategy.HYBRID, .025, 2, 1, 1.5, .6),
                "target", 0, .5, VoronoiMorphEffect.ContentMode.LIVE_MAPPING);
        var morphTrajectory = EffectParameterPolicies.VORONOI_MORPH.createParameterTrajectory(List.of(
                new Keyframe<>(0, new VoronoiMorphEffect.Parameters(configuration, 0), InterpolationMode.LINEAR),
                new Keyframe<>(2, new VoronoiMorphEffect.Parameters(configuration, 1), InterpolationMode.HOLD)));
        var morph = new EffectStackEntry<>(7, 0, morphTrajectory, EffectRegion.FULL_IMAGE);
        return new Recipe("source", new EffectStack(List.of(ordinary, morph)), 3, List.of(new Recipe.SourcePause(.5, 1)));
    }

    /** Runs a scripted menu interaction, restoring the process output stream afterward.
     * @param commands newline-separated console answers
     * @return captured menu output and error messages
     */
    private static String runEditor(String commands) {
        return ConsoleTestOutput.capture(() -> {
            try (var scanner = new Scanner(commands)) {
                new AdvancedRecipeBuilder(scanner, new Recipe("source", new EffectStack())).edit(CLITestWorkspace.recipeFiles(scanner));
            }
        });
    }

    /** Reads the serialized result through the production codec.
     * @param path saved recipe JSON
     * @return decoded typed recipe
     * @throws Exception if reading or decoding fails
     */
    private static Recipe readRecipe(Path path) throws Exception {
        return RecipeJsonCodec.decodeRecipe(Files.readString(path));
    }

    /** Creates a deterministic patterned source with distinct channel values.
     * @param width image width
     * @param height image height
     * @param multiplier pattern variation
     * @return generated ARGB test image
     */
    private static BufferedImage createImage(int width, int height, int multiplier) {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, 0xff000000 | ((x * 13 * multiplier) & 255) << 16 | ((y * 17) & 255) << 8 | (x + y));
            }
        }
        return image;
    }

    /** Reads the complete image for an exact pixel comparison.
     * @param image source image
     * @return row-major packed ARGB values
     */
    private static int[] readARGBPixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    /** Rejects a failed regression condition with its specific explanation.
     * @param condition required test outcome
     * @param message failure explanation
     */
    private static void assertCondition(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
