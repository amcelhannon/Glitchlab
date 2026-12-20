package org.glitchlab.app;

import java.io.IOException;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Scanner;
import java.util.concurrent.ThreadLocalRandom;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.generation.ActivationCurve;
import org.glitchlab.api.generation.EffectCatalog;
import org.glitchlab.api.generation.EffectParameterPolicies;
import org.glitchlab.api.generation.EffectParameterPolicy;
import org.glitchlab.api.generation.InterpolationMode;
import org.glitchlab.api.generation.Keyframe;
import org.glitchlab.api.generation.ParameterTrajectory;
import org.glitchlab.api.generation.SamplingPolicy;
import org.glitchlab.api.generation.SamplingOptions;
import org.glitchlab.api.morph.VoronoiMorphEffect;
import org.glitchlab.api.morph.VoronoiMorphParameters;
import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.RecipeJsonCodec;
import org.glitchlab.api.stack.EffectStack;
import org.glitchlab.api.stack.EffectStackEntry;

/**
 * Interactive editor of resolved recipes. Each completed edit replaces the immutable
 * recipe; failed edits leave the previous configuration intact. File paths are resolved
 * separately from the logical source identifiers stored in JSON.
 * Inspection displays the full JSON configuration without editing or saving it.
 * Generation resolves parameter records immediately; history retains those exact records
 * and renderer seeds, rather than storing instructions to resample them. History is
 * confined to this editing session and never includes prepared renderers or images.
 * Main handles media binding, previews and animation export. The editor returns
 * configuration to the guided builder and retains history while that session is open.
 */
final class AdvancedRecipeBuilder {
    /** Shared input stream; its lifetime belongs to the enclosing CLI. */
    private final Scanner input;
    /** Shared native record input. */
    private final ConsoleInput console;
    /** Last successfully validated recipe, independent of chosen media files. */
    private Recipe recipe;
    /** Successful edits retained in reverse chronological order. */
    private final ArrayDeque<Recipe> undoHistory = new ArrayDeque<>();
    /** Undone recipes, available until a different configuration is committed. */
    private final ArrayDeque<Recipe> redoHistory = new ArrayDeque<>();

    /**
     * Creates an editor using the caller's console input.
     * @param input scanner shared with the surrounding CLI
     * @param initialRecipe current recipe received from the guided builder
     */
    AdvancedRecipeBuilder(Scanner input, Recipe initialRecipe) {
        this.input = input;
        this.console = new ConsoleInput(input);
        this.recipe = java.util.Objects.requireNonNull(initialRecipe);
    }

    /** Application-owned recipe persistence commands; the editor never sees filesystem paths. */
    interface RecipeFiles {
        /**
         * Loads a recipe selected by the application.
         * @return validated recipe
         * @throws IOException if loading fails
         */
        Recipe load() throws IOException;
        /**
         * Saves the current recipe through the application.
         * @param recipe configuration to save
         * @throws IOException if saving fails
         */
        void save(Recipe recipe) throws IOException;
    }

    /** Edits the supplied recipe until the user returns or closes input.
     * @param files application-owned load/save actions
     * @return last successfully committed recipe, including all resolved settings
     */
    Recipe edit(RecipeFiles files) {
        while (true) {
            try {
                System.out.println("\nSource: " + recipe.sourceId() + "; duration: "
                        + recipe.durationSeconds() + " s; pauses: " + recipe.sourcePauses());
                var entries = recipe.stack().entries();
                for (int index = 0; index < entries.size(); index++) {
                    var entry = entries.get(index);
                    System.out.println((index + 1) + ": " + entry.trajectory().parameterPolicy().getName()
                            + ", start " + entry.startTimeSeconds() + " s, "
                            + entry.trajectory().keyframes().size() + " parameter keyframes");
                }
                switch (ask("1 source schedule | 2 add | 3 edit | 4 remove | 5 move"
                        + " | 7 load JSON | 8 thresholds | 9 save JSON | 10 inspect recipe"
                        + " | 11 generate effect | 12 regenerate parameters | 13 undo | 14 redo | 15 region | 0 return to guided builder", "0")) {
                    case "0" -> { return recipe; }
                    case "15" -> editRegion();
                    case "1" -> commitRecipeEdit(readSourceSchedule());
                    case "2" -> replaceStack(recipe.stack().addConfiguredEffect(readEffectEntry(null)));
                    case "3" -> {
                        var updatedEntries = new ArrayList<>(entries);
                        int index = readStackIndex();
                        updatedEntries.set(index, readEffectEntry(updatedEntries.get(index)));
                        replaceStack(new EffectStack(updatedEntries));
                    }
                    case "4" -> {
                        var updatedEntries = new ArrayList<>(entries);
                        updatedEntries.remove(readStackIndex());
                        replaceStack(new EffectStack(updatedEntries));
                    }
                    case "5" -> {
                        var updatedEntries = new ArrayList<>(entries);
                        int sourceIndex = readStackIndex();
                        int destinationIndex = readStackIndex();
                        updatedEntries.add(destinationIndex, updatedEntries.remove(sourceIndex));
                        replaceStack(new EffectStack(updatedEntries));
                    }
                    case "7" -> commitRecipeEdit(files.load());
                    case "8" -> printEffectGuidance();
                    case "9" -> files.save(recipe);
                    case "10" -> System.out.println(RecipeJsonCodec.encodeRecipe(recipe));
                    case "11" -> replaceStack(recipe.stack().addConfiguredEffect(readGeneratedEffectEntry()));
                    case "12" -> {
                        int index = readStackIndex();
                        var updatedEntries = new ArrayList<>(entries);
                        updatedEntries.set(index, regenerateEffectParameters(updatedEntries.get(index)));
                        replaceStack(new EffectStack(updatedEntries));
                    }
                    case "13" -> undoRecipeEdit();
                    case "14" -> redoRecipeEdit();
                    default -> System.out.println("Unknown choice");
                }
            } catch (NoSuchElementException end) {
                return recipe;
            } catch (IOException | IllegalArgumentException failure) {
                System.out.println("Error: " + failure.getMessage());
            }
        }
    }

    /**
     * Changes only an occurrence's region and commits it to the normal history.
     * @throws IllegalArgumentException if the region or index is invalid
     */
    void editRegion() {
        var entries = new ArrayList<>(recipe.stack().entries());
        int index = readStackIndex();
        var previous = entries.get(index);
        var region = console.readEffectRegion(previous.trajectory().parameterPolicy().getDefinition(), previous.region());
        entries.set(index, replaceRegion(previous, region));
        replaceStack(new EffectStack(entries));
    }

    /**
     * Preserves all occurrence settings except its resolved region.
     * @param previous configured occurrence
     * @param region replacement rectangle
     * @param <P> concrete parameter type
     * @return immutable updated occurrence
     */
    private static <P> EffectStackEntry<P> replaceRegion(EffectStackEntry<P> previous, EffectRegion region) {
        return new EffectStackEntry<>(previous.seed(), previous.rendererTimeOffsetSeconds(),
                previous.trajectory(), region, previous.startTimeSeconds(), previous.activation());
    }

    /** Returns the current immutable configuration without prompting.
     * @return last committed recipe
     */
    Recipe getRecipe() { return recipe; }

    /**
     * Replaces the ordered effects without changing the source clock or pauses.
     * @param stack validated replacement stack
     */
    private void replaceStack(EffectStack stack) {
        commitRecipeEdit(new Recipe(recipe.sourceId(), stack, recipe.durationSeconds(), recipe.sourcePauses()));
    }

    /**
     * Adopts a validated replacement and records the previous snapshot only when
     * its configuration actually changes. A new edit abandons any undone branch.
     * @param replacement completely constructed recipe, never a partial edit
     */
    private void commitRecipeEdit(Recipe replacement) {
        if (recipe.equals(replacement)) return;
        undoHistory.push(recipe);
        recipe = replacement;
        redoHistory.clear();
    }

    /** Restores the preceding recipe without resampling parameters or changing its seeds. */
    private void undoRecipeEdit() {
        if (undoHistory.isEmpty()) {
            System.out.println("Nothing to undo");
            return;
        }
        redoHistory.push(recipe);
        recipe = undoHistory.pop();
    }

    /** Restores the most recently undone recipe without creating a new editing branch. */
    private void redoRecipeEdit() {
        if (redoHistory.isEmpty()) {
            System.out.println("Nothing to redo");
            return;
        }
        undoHistory.push(recipe);
        recipe = redoHistory.pop();
    }

    /**
     * Reads the output duration and explicit source pauses; the Recipe constructor
     * validates the complete schedule before the caller adopts it.
     * @return replacement recipe retaining the current stack
     */
    private Recipe readSourceSchedule() {
        String sourceId = ask("Logical source identifier", recipe.sourceId());
        double duration = readDouble("Output duration (seconds)", recipe.durationSeconds());
        int count = readCount("Number of source pauses", recipe.sourcePauses().size(), 0);
        var pauses = new ArrayList<Recipe.SourcePause>();
        for (int index = 0; index < count; index++) {
            var previousPause = index < recipe.sourcePauses().size() ? recipe.sourcePauses().get(index) : null;
            double start = readDouble("Pause start (output seconds)",
                    previousPause == null ? 0 : previousPause.startSeconds());
            double end = readDouble("Pause end (output seconds)",
                    previousPause == null ? duration : previousPause.endSeconds());
            pauses.add(new Recipe.SourcePause(start, end));
        }
        return new Recipe(sourceId, recipe.stack(), duration, pauses);
    }

    /**
     * Reads a one-based stack position and validates it before mutation.
     * @return zero-based index of an existing occurrence
     */
    private int readStackIndex() {
        int index = readCount("Stack position (1–" + recipe.stack().entries().size() + ")", 1, 1) - 1;
        if (index >= recipe.stack().entries().size()) throw new IllegalArgumentException("Invalid stack position");
        return index;
    }

    /**
     * Configures an occurrence's parameters and clocks. Keeping the existing type
     * preserves its trajectory unless the user explicitly requests parameter editing.
     * Changing the type starts with fresh parameters and full activation by default.
     * @param previous existing occurrence, or null when adding
     * @return validated typed occurrence
     */
    private EffectStackEntry<?> readEffectEntry(EffectStackEntry<?> previous) {
        var previousPolicy = previous == null ? EffectParameterPolicies.SCANLINES : previous.trajectory().parameterPolicy();
        var parameterPolicy = readEffectPolicy(false, previousPolicy.getName());
        boolean sameEffectType = previous != null && previousPolicy == parameterPolicy;
        ParameterTrajectory<?> trajectory;
        if (sameEffectType && !readBoolean("Edit parameter keyframes?", false)) {
            trajectory = previous.trajectory();
        } else if (parameterPolicy == EffectParameterPolicies.VORONOI_MORPH) {
            trajectory = readMorphTrajectory(sameEffectType ? previous : null);
        } else {
            trajectory = readOrdinaryTrajectory(parameterPolicy, sameEffectType ? previous : null);
        }
        return readOccurrenceSettings(trajectory, previous);
    }

    /**
     * Reads renderer and scheduling settings for an already resolved trajectory.
     * Both manual and automatic creation use the same occurrence configuration.
     * @param trajectory resolved, typed parameter keyframes
     * @param previous occurrence being edited, or null for a new occurrence
     * @return validated occurrence retaining unrelated settings by default
     */
    private EffectStackEntry<?> readOccurrenceSettings(ParameterTrajectory<?> trajectory, EffectStackEntry<?> previous) {
        boolean sameEffectType = previous != null
                && previous.trajectory().parameterPolicy() == trajectory.parameterPolicy();
        // Suggest a fresh seed only on addition; the accepted seed is stored in the recipe.
        long suggestedSeed = previous == null ? ThreadLocalRandom.current().nextLong() : previous.seed();
        long seed = Long.parseLong(ask("Renderer seed", Long.toString(suggestedSeed)));
        double offset = readDouble("Renderer time offset (seconds)",
                previous == null ? 0 : previous.rendererTimeOffsetSeconds());
        double start = readDouble("Effect start (output seconds)",
                previous == null ? 0 : previous.startTimeSeconds());
        System.out.println("Region: normalized image edges [0, 1]; left/top inclusive, right/bottom exclusive.");
        var region = console.readEffectRegion(trajectory.parameterPolicy().getDefinition(),
                previous == null ? EffectRegion.FULL_IMAGE : previous.region());
        ActivationCurve activation = sameEffectType ? previous.activation() : ActivationCurve.FULL_ACTIVATION;
        if (readBoolean("Edit activation keyframes?", false)) activation = readActivationCurve(activation);
        return new EffectStackEntry<>(seed, offset, trajectory, region, start, activation);
    }

    /**
     * Selects an ordinary effect explicitly or through the catalog's automatic pool,
     * then resolves its complete trajectory before collecting occurrence settings.
     * Explicit selection may include Wave Distortion; automatic selection excludes it
     * and Voronoi according to the catalog. Morphs must be configured manually.
     * @return new resolved occurrence, not yet committed to the current recipe
     */
    private EffectStackEntry<?> readGeneratedEffectEntry() {
        var parameterPolicy = readEffectPolicy(true, "RANDOM");
        SamplingPolicy samplingPolicy = console.readEnum("Parameter sampling policy", SamplingPolicy.PREFERRED);
        long samplingSeed = readSamplingSeed(samplingPolicy);
        int count = readCount("Number of generated parameter keyframes", 1, 1);
        var times = new ArrayList<Double>();
        for (int index = 0; index < count; index++) {
            times.add(readDouble("Generated keyframe time (local seconds)", index));
        }
        InterpolationMode interpolation = count == 1 ? InterpolationMode.HOLD
                : readInterpolationMode(InterpolationMode.SMOOTH);
        var trajectory = parameterPolicy.createParameterTrajectory(samplingSeed, samplingPolicy, times, interpolation);
        return readOccurrenceSettings(trajectory, null);
    }

    /**
     * Replaces only the selected ordinary occurrence's parameter values. Its existing
     * timing, interval modes, renderer seed, region and activation remain authoritative.
     * The policy generates all targets together to preserve automatically fixed structure.
     * @param <P> effect-specific parameter type
     * @param previous occurrence selected for regeneration
     * @return validated replacement occurrence, not yet committed
     */
    private <P> EffectStackEntry<P> regenerateEffectParameters(EffectStackEntry<P> previous) {
        var parameterPolicy = previous.trajectory().parameterPolicy();
        if (parameterPolicy.getDefinition().requiresPreparation()) {
            throw new IllegalArgumentException("Voronoi preparation and progress must be configured manually");
        }
        SamplingPolicy samplingPolicy = console.readEnum("Parameter sampling policy", SamplingPolicy.PREFERRED);
        long samplingSeed = readSamplingSeed(samplingPolicy);
        return previous.regenerateParameters(samplingSeed, new SamplingOptions(samplingPolicy));
    }

    /**
     * Requests a reproducible parameter seed only when the policy uses random draws.
     * Exact preferred settings are independent of the seed.
     * @param samplingPolicy selected artistic sampling policy
     * @return sampling seed, or zero when no random draws are required
     */
    private long readSamplingSeed(SamplingPolicy samplingPolicy) {
        return samplingPolicy == SamplingPolicy.EXACT_PREFERRED ? 0L : readSuggestedSeed("Sampling seed");
    }

    /**
     * Suggests a fresh signed long while allowing the caller to reproduce a previous draw.
     * @param prompt description of the independent seed being requested
     * @return explicitly accepted seed
     */
    private long readSuggestedSeed(String prompt) {
        return Long.parseLong(ask(prompt, Long.toString(ThreadLocalRandom.current().nextLong())));
    }

    /** Displays the catalog's preferred values and parameter guidance without modifying the recipe.
     * Morph preparation is manual-only; its library defaults supply the reference context.
     */
    private void printEffectGuidance() {
        for (var parameterPolicy : EffectParameterPolicies.getAllParameterPolicies()) {
            System.out.println("\n" + parameterPolicy.getName());
            if (parameterPolicy == EffectParameterPolicies.VORONOI_MORPH) {
                ConsoleInput.printRecordGuidance(new VoronoiMorphEffect.Parameters(createDefaultMorphConfiguration(), 0));
            } else {
                ConsoleInput.printRecordGuidance(parameterPolicy.sampleParameters(0, SamplingPolicy.EXACT_PREFERRED));
            }
        }
        // Region selection is not part of any effect's parameter record.
        System.out.println("Scanline recommended minimum random region height (fraction): "
                + new org.glitchlab.thresholds.ScanLineThresholds().minimumRegionHeight());
    }

    /** Supplies the initial manual morph reference settings, not a generated effect.
     * @return default physical settings and logical target reference
     */
    private static VoronoiMorphEffect.MorphConfiguration createDefaultMorphConfiguration() {
        return new VoronoiMorphEffect.MorphConfiguration(VoronoiMorphParameters.defaults(), "target", 0, 0,
                VoronoiMorphEffect.ContentMode.FIXED_IMAGE);
    }

    /** Selects a catalog policy by its actual identifier, optionally using automatic selection.
     * @param generated whether to offer automatic selection and omit manual-only morphs
     * @param fallback default identifier or RANDOM
     * @return selected authoritative policy
     */
    private EffectParameterPolicy<?> readEffectPolicy(boolean generated, String fallback) {
        var policies = EffectParameterPolicies.getAllParameterPolicies().stream()
                .filter(policy -> !generated || !policy.getDefinition().requiresPreparation()).toList();
        String selection = ask("Effect " + policies.stream().map(EffectParameterPolicy::getName).toList()
                + (generated ? " / RANDOM" : ""), fallback);
        if (generated && selection.equalsIgnoreCase("RANDOM")) {
            var selectedPolicy = EffectParameterPolicies.findParameterPolicy(EffectCatalog.selectRandomEffect(
                    readSuggestedSeed("Effect selection seed")).getName());
            System.out.println("Selected " + selectedPolicy.getName());
            return selectedPolicy;
        }
        return policies.stream().filter(policy -> policy.getName().equalsIgnoreCase(selection))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown effect: " + selection));
    }

    /**
     * Reads each ordinary keyframe directly into the policy's parameter type.
     * Positional text stays at the CLI boundary; the policy validates the completed trajectory.
     * @param <P> concrete effect parameter type
     * @param parameterPolicy authoritative effect policy
     * @param previous occurrence of the same type, or null for a new trajectory
     * @return validated trajectory with explicit interpolation modes
     */
    private <P> ParameterTrajectory<P> readOrdinaryTrajectory(
            EffectParameterPolicy<P> parameterPolicy, EffectStackEntry<?> previous) {
        var previousKeyframes = previous == null ? List.<Keyframe<?>>of() : previous.trajectory().keyframes();
        int count = readCount("Number of parameter keyframes", Math.max(1, previousKeyframes.size()), 1);
        var keyframes = new ArrayList<Keyframe<P>>();
        for (int index = 0; index < count; index++) {
            var previousKeyframe = index < previousKeyframes.size() ? previousKeyframes.get(index) : null;
            double time = readDouble("Keyframe time (local seconds)",
                    previousKeyframe == null ? index : previousKeyframe.seconds());
            P defaults = previousKeyframe == null
                    ? parameterPolicy.sampleParameters(0, SamplingPolicy.EXACT_PREFERRED)
                    : parameterPolicy.getDefinition().getParameterType().cast(previousKeyframe.value());
            P parameters = console.readParameterRecord(parameterPolicy.getDefinition().getParameterType(), defaults);
            var transition = readInterpolationMode(previousKeyframe == null ? InterpolationMode.HOLD
                    : previousKeyframe.transitionModeToNext());
            keyframes.add(new Keyframe<>(time, parameters, transition));
        }
        return parameterPolicy.createParameterTrajectory(keyframes);
    }

    /**
     * Reads fixed morph preparation settings once, then varies only progress across
     * the occurrence's keyframes. The existing policy checks preparation compatibility.
     * @param previous existing morph occurrence, or null for a new morph
     * @return typed Voronoi progress trajectory
     */
    private ParameterTrajectory<VoronoiMorphEffect.Parameters> readMorphTrajectory(EffectStackEntry<?> previous) {
        var previousKeyframes = previous == null ? List.<Keyframe<?>>of() : previous.trajectory().keyframes();
        var previousConfiguration = previousKeyframes.isEmpty() ? createDefaultMorphConfiguration()
                : ((VoronoiMorphEffect.Parameters) previousKeyframes.getFirst().value()).configuration();
        var configuration = console.readParameterRecord(VoronoiMorphEffect.MorphConfiguration.class,
                previousConfiguration);
        int count = readCount("Number of progress keyframes", Math.max(1, previousKeyframes.size()), 1);
        var keyframes = new ArrayList<Keyframe<VoronoiMorphEffect.Parameters>>();
        for (int index = 0; index < count; index++) {
            var previousKeyframe = index < previousKeyframes.size() ? previousKeyframes.get(index) : null;
            double time = readDouble("Progress keyframe time (local seconds)",
                    previousKeyframe == null ? index : previousKeyframe.seconds());
            double progress = readDouble("Morph progress [0,1]", previousKeyframe == null ? 0
                    : ((VoronoiMorphEffect.Parameters) previousKeyframe.value()).progress());
            keyframes.add(new Keyframe<>(time, new VoronoiMorphEffect.Parameters(configuration, progress),
                    readInterpolationMode(previousKeyframe == null ? InterpolationMode.HOLD : previousKeyframe.transitionModeToNext())));
        }
        return EffectParameterPolicies.VORONOI_MORPH.createParameterTrajectory(keyframes);
    }

    /**
     * Reads native activation strength and interpolation independently of parameter targets.
     * The occurrence's policy rejects unsupported partial activation for prepared morphs.
     * @param previous curve used for prompt defaults
     * @return validated activation curve
     */
    private ActivationCurve readActivationCurve(ActivationCurve previous) {
        var previousKeyframes = previous.keyframes();
        int count = readCount("Number of activation keyframes", previousKeyframes.size(), 1);
        var frames = new ArrayList<Keyframe<Double>>();
        for (int index = 0; index < count; index++) {
            var previousKeyframe = index < previousKeyframes.size() ? previousKeyframes.get(index) : null;
            double time = readDouble("Activation time (local seconds)",
                    previousKeyframe == null ? index : previousKeyframe.seconds());
            double strength = readDouble("Activation strength [0,1]",
                    previousKeyframe == null ? 1 : previousKeyframe.value());
            var transition = readInterpolationMode(previousKeyframe == null ? InterpolationMode.HOLD
                    : previousKeyframe.transitionModeToNext());
            frames.add(new Keyframe<>(time, strength, transition));
        }
        return new ActivationCurve(frames);
    }

    /** Reads an interval transition without conflating parameter and activation clocks.
     * @param previous default interpolation mode
     * @return selected transition toward the next keyframe
     */
    private InterpolationMode readInterpolationMode(InterpolationMode previous) {
        return console.readEnum("Transition to next keyframe", previous);
    }

    /** Reads a count subject to the minimum required by the receiving collection or setting.
     * @param prompt setting label
     * @param fallback default number
     * @param minimum inclusive minimum count
     * @return parsed integer count
     */
    private int readCount(String prompt, int fallback, int minimum) {
        return ConsoleInput.parseInteger(ask(prompt, Integer.toString(fallback)), minimum, Integer.MAX_VALUE);
    }

    /** Parses a finite scalar, leaving effect-specific range validation to the typed record.
     * @param prompt setting label
     * @param fallback default number
     * @return parsed finite number; the receiving domain validates its range
     */
    private double readDouble(String prompt, double fallback) {
        return ConsoleInput.parseDecimal(ask(prompt, Double.toString(fallback)), -Double.MAX_VALUE, Double.MAX_VALUE);
    }

    /** Reads an explicit yes/no choice without silently interpreting invalid input.
     * @param prompt question label
     * @param fallback default answer
     * @return explicitly selected Boolean answer
     */
    private boolean readBoolean(String prompt, boolean fallback) {
        return ConsoleInput.parseBoolean(ask(prompt + " (y/n)", fallback ? "y" : "n"));
    }

    /** Delegates common prompt formatting and default handling to the CLI input utility.
     * @param prompt label shown to the user
     * @param fallback value selected by an empty input line
     * @return trimmed answer or fallback
     */
    private String ask(String prompt, String fallback) {
        return ConsoleInput.ask(input, prompt, fallback);
    }
}
