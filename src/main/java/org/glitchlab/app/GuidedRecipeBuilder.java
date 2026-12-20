package org.glitchlab.app;

import org.glitchlab.api.stack.*;

import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.generation.ActivationCurve;
import org.glitchlab.api.generation.ArtisticExampleParameterGenerator;
import org.glitchlab.api.generation.ArtisticExampleParameterGenerator.Strength;
import org.glitchlab.api.generation.EffectParameterPolicies;
import org.glitchlab.api.generation.EffectParameterPolicy;
import org.glitchlab.api.morph.VoronoiMorphEffect;
import org.glitchlab.api.generation.InterpolationMode;
import org.glitchlab.api.generation.Keyframe;
import org.glitchlab.api.generation.SamplingOptions;
import org.glitchlab.api.generation.SamplingPolicy;
import org.glitchlab.api.morph.VoronoiMorphParameters;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import org.glitchlab.api.recipe.Recipe;
import org.glitchlab.api.recipe.RecipeJsonCodec;

/** Constructs typed recipes through convenient presets and delegates detailed editing to the advanced builder.
 * Media loading and export belong to Main. */
final class GuidedRecipeBuilder {
    /** Ordinary effect policies in menu order. */
    private static final EffectParameterPolicy<?>[] EFFECTS = EffectParameterPolicies.getAllParameterPolicies().stream()
            .filter(policy -> !policy.getDefinition().requiresPreparation())
            .toArray(EffectParameterPolicy<?>[]::new);
    /** Fraction at which the guided comparison fade-in ends; independent of morph timing. */
    private static final double FADE_IN_END_FRACTION = .25;
    /** Fraction at which the comparison fade-out begins. */
    private static final double FADE_OUT_START_FRACTION = .75;
    /** Fraction at which the first comparison burst starts. */
    private static final double FIRST_BURST_START_FRACTION = .15;
    /** Fraction at which the first comparison burst ends. */
    private static final double FIRST_BURST_END_FRACTION = .3;
    /** Fraction at which the second comparison burst starts. */
    private static final double SECOND_BURST_START_FRACTION = .55;
    /** Fraction at which the second comparison burst ends. */
    private static final double SECOND_BURST_END_FRACTION = .8;
    /** Caller-owned console input stream. */
    private final Scanner input;
    /** Shared scalar prompting rules; never owns the input stream. */
    private final ConsoleInput console;

    /**
     * Creates the guided builder using the caller-owned scanner.
     * @param input scanner for user interaction
     */
    GuidedRecipeBuilder(Scanner input) {
        this.input = input;
        this.console = new ConsoleInput(input);
    }

    /** Builds a simple still-image recipe using one or more constant effects.
     * @param multiple whether to ask for the initial number of effects
     * @return resolved recipe, ready for further editing
     */
    Recipe buildStillRecipe(boolean multiple) {
        int count = multiple ? console.readInteger("Number of glitches", 2, 1, Integer.MAX_VALUE) : 1;
        return new Recipe("source", new EffectStack(readEffectStackEntries(count)));
    }

    /** Builds a timed recipe with constant parameters or explicitly chosen endpoints.
     * @param animatedParameters whether to request a second parameter keyframe for each effect
     * @return resolved recipe independent of the selected media
     */
    Recipe buildAnimationRecipe(boolean animatedParameters) {
        double duration = console.readDecimal("Duration (seconds)", 2, Double.MIN_VALUE, Double.MAX_VALUE);
        var entries = new ArrayList<>(readEffectStackEntries(console.readInteger("Number of effects", 1, 1, Integer.MAX_VALUE)));
        if (animatedParameters) {
            for (int index = 0; index < entries.size(); index++) {
                var start = entries.get(index);
                var parameterPolicy = start.trajectory().parameterPolicy();
                System.out.println("End settings for " + parameterPolicy.getName());
                entries.set(index, createAnimatedEntry(parameterPolicy, start, duration));
            }
        }
        return new Recipe("source", new EffectStack(entries), duration, List.of());
    }

    /** Offers detailed editing without discarding the already resolved guided recipe.
     * Re-entering the same advanced editor preserves its session history.
     * @param initialRecipe current guided configuration
     * @param startAdvanced whether to enter advanced editing immediately
     * @param files application-owned persistence actions
     * @return final configuration for Main, never a media provider or export job
     */
    Recipe finishRecipe(Recipe initialRecipe, boolean startAdvanced, AdvancedRecipeBuilder.RecipeFiles files) {
        var advancedBuilder = new AdvancedRecipeBuilder(input, initialRecipe);
        Recipe currentRecipe = startAdvanced ? advancedBuilder.edit(files) : initialRecipe;
        while (true) {
            System.out.println("Recipe: " + currentRecipe.stack().entries().size() + " effects, "
                    + currentRecipe.durationSeconds() + " seconds");
            switch (console.readMenuChoice("Recipe", 1, "Continue to output", "Advanced editing", "Inspect recipe", "Configure effect region", "Artistic stack recommendations")) {
                case 1 -> { return currentRecipe; }
                case 2 -> currentRecipe = advancedBuilder.edit(files);
                case 3 -> System.out.println(RecipeJsonCodec.encodeRecipe(currentRecipe));
                case 4 -> {
                    try {
                        advancedBuilder.editRegion();
                        currentRecipe = advancedBuilder.getRecipe();
                    } catch (IllegalArgumentException invalid) {
                        System.out.println("Invalid region: " + invalid.getMessage());
                    }
                }
                case 5 -> printStackRecommendations();
                default -> throw new AssertionError("Invalid recipe action");
            }
        }
    }

    /** Displays optional artistic guidance without altering the configured stack. */
    static void printStackRecommendations() {
        for (var intensity : org.glitchlab.api.generation.EffectStackRecommendations.Intensity.values()) {
            var count = org.glitchlab.api.generation.EffectStackRecommendations.recommendedSimultaneousEffectCount(intensity);
            System.out.println(intensity + ": " + (count.minimum().isPresent()
                    ? count.minimum().getAsInt() + "–" + count.maximum().getAsInt() + " concurrent effects"
                    : "no recommended count limit"));
        }
        for (var pair : org.glitchlab.api.generation.EffectStackRecommendations.preferredEffectOrderPairs()) {
            System.out.println("Prefer " + pair.before().getName() + " before " + pair.after().getName());
        }
    }

    /** Builds an ordinary-effect trajectory spanning approved weak and strong examples.
     * The independent artistic sweep, not normal playback, evaluates the normalized range.
     * @return resolved one-effect recipe for artistic exploration
     */
    Recipe buildArtisticSweep() {
        var parameterPolicy = readEffectPolicy(4);
        long seed = console.readLong("Renderer seed", ThreadLocalRandom.current().nextLong());
        return createArtisticSweep(parameterPolicy, seed);
    }

    /** Constructs the typed trajectory for the selected artistic range.
     * @param parameterPolicy ordinary-effect policy
     * @param seed renderer seed, fixed across samples
     * @param <P> concrete parameter type
     * @return resolved sweep recipe
     */
    private static <P> Recipe createArtisticSweep(EffectParameterPolicy<P> parameterPolicy, long seed) {
        var definition = parameterPolicy.getDefinition();
        P weak = ArtisticExampleParameterGenerator.generate(definition, Strength.WEAK);
        P strong = ArtisticExampleParameterGenerator.generate(definition, Strength.STRONG);
        var trajectory = parameterPolicy.createParameterTrajectory(List.of(
                new Keyframe<>(0, weak, InterpolationMode.LINEAR), new Keyframe<>(1, strong, InterpolationMode.HOLD)));
        return new Recipe("source", new EffectStack(List.of(new EffectStackEntry<>(seed, 0, trajectory, EffectRegion.FULL_IMAGE))), 1, List.of());
    }

    /**
     * Reads the initial effects and permits editing or reordering a multi-effect stack.
     * @param count initial number of occurrences
     * @return immutable list in application order
     */
    private List<EffectStackEntry<?>> readEffectStackEntries(int count) {
        var stack = new ArrayList<EffectStackEntry<?>>();
        for (int index = 0; index < count; index++) stack.add(readEffectEntry(index, null));
        while (stack.size() > 1) {
            System.out.println("\nEffects in application order:");
            for (int index = 0; index < stack.size(); index++) {
                var entry = stack.get(index);
                var parameterPolicy = entry.trajectory().parameterPolicy();
                System.out.println((index + 1) + ". " + parameterPolicy.getName() + " " + entry.trajectory().keyframes().getFirst().value());
            }
            int choice = console.readMenuChoice("Stack", 1, "Continue", "Edit", "Remove", "Move", "Add");
            if (choice == 1) break;
            if (choice == 5) {
                stack.add(readEffectEntry(stack.size(), null)); continue;
            }
            int index = console.readInteger("Effect position", 1, 1, stack.size()) - 1;
            if (choice == 2) stack.set(index, readEffectEntry(index, stack.get(index)));
            else if (choice == 3) stack.remove(index);
            else stack.add(console.readInteger("New position", index + 1, 1, stack.size()) - 1, stack.remove(index));
        }
        return List.copyOf(stack);
    }

    /**
     * Selects an ordinary effect and reads its constant parameters. Editing retains
     * the existing seed and region; a new occurrence receives a fresh seed suggestion.
     * @param index zero-based stack position used for the initial effect suggestion
     * @param previous existing occurrence when editing, otherwise null
     * @return typed constant occurrence
     */
    private EffectStackEntry<?> readEffectEntry(int index, EffectStackEntry<?> previous) {
        int suggestedEffect = previous == null ? (index % EFFECTS.length) + 1
                : Arrays.asList(EFFECTS).indexOf(previous.trajectory().parameterPolicy()) + 1;
        var parameterPolicy = readEffectPolicyWithRandom(suggestedEffect);
        return readConstantEntry(parameterPolicy, previous);
    }

    /**
     * Reads constant values using the typed policy. Generated values remain typed;
     * only the manual prompt converts values to text for display and editing.
     * @param parameterPolicy authoritative effect policy
     * @param previous existing occurrence when editing, otherwise null
     * @param <P> effect-specific parameter type
     * @return occurrence with resolved constant parameters
     */
    private <P> EffectStackEntry<P> readConstantEntry(EffectParameterPolicy<P> parameterPolicy,
            EffectStackEntry<?> previous) {
        boolean sameEffectType = previous != null && previous.trajectory().parameterPolicy() == parameterPolicy;
        int mode = sameEffectType
                ? console.readMenuChoice("Settings for " + parameterPolicy.getName(), 4,
                        "Preferred", "Randomized", "Customize manually", "Keep current parameters")
                : console.readMenuChoice("Settings for " + parameterPolicy.getName(), 1,
                        "Preferred", "Randomized", "Customize manually");
        long seed = console.readLong("Renderer seed", previous == null ? ThreadLocalRandom.current().nextLong() : previous.seed());
        P parameters;
        if (mode == 4) {
            parameters = parameterPolicy.getDefinition().getParameterType().cast(previous.trajectory().keyframes().getFirst().value());
        } else if (mode == 2) {
            long samplingSeed = console.readLong("Sampling seed", ThreadLocalRandom.current().nextLong());
            parameters = parameterPolicy.sampleParameters(samplingSeed, readSamplingPolicy(false));
        } else {
            // Exact preferred sampling does not depend on the seed.
            parameters = parameterPolicy.sampleParameters(0, SamplingPolicy.EXACT_PREFERRED);
            if (mode == 3) {
                P defaults = sameEffectType
                        ? parameterPolicy.getDefinition().getParameterType().cast(previous.trajectory().keyframes().getFirst().value()) : parameters;
                parameters = console.readParameterRecordWithRetry(parameterPolicy.getDefinition().getParameterType(), defaults);
            }
        }
        return new EffectStackEntry<>(seed, previous == null ? 0 : previous.rendererTimeOffsetSeconds(),
                parameterPolicy.createConstantTrajectory(parameters),
                previous == null ? EffectRegion.FULL_IMAGE : previous.region(),
                previous == null ? 0 : previous.startTimeSeconds(),
                sameEffectType ? previous.activation() : ActivationCurve.FULL_ACTIVATION);
    }

    /**
     * Creates actual timed endpoints rather than stretching a normalized preview during playback.
     * @param parameterPolicy authoritative effect policy
     * @param previous occurrence whose renderer and scheduling settings are retained
     * @param duration actual playback endpoint in seconds
     * @param <P> parameter type
     * @return occurrence with explicit output-local keyframe times
     */
    private <P> EffectStackEntry<P> createAnimatedEntry(EffectParameterPolicy<P> parameterPolicy,
            EffectStackEntry<?> previous, double duration) {
        P initial = parameterPolicy.getDefinition().getParameterType().cast(previous.trajectory().keyframes().getFirst().value());
        P endpoint = console.readParameterRecordWithRetry(parameterPolicy.getDefinition().getParameterType(), initial);
        var trajectory = parameterPolicy.createParameterTrajectory(List.of(
                new Keyframe<>(0, initial, InterpolationMode.LINEAR),
                new Keyframe<>(duration, endpoint, InterpolationMode.HOLD)));
        return new EffectStackEntry<>(previous.seed(), previous.rendererTimeOffsetSeconds(), trajectory,
                previous.region(), previous.startTimeSeconds(), previous.activation());
    }

    /** Builds resolved comparison variants without loading or rendering media.
     * @param all compare all ordinary effects, rather than user-selected variants
     * @param duration exact output duration; zero creates still variants
     * @return immutable labeled recipes for the common exporter
     */
    List<EffectComparisonGenerator.Variant> buildComparisonVariants(boolean all, double duration) {
        boolean animated = duration > 0;
        var variants = new ArrayList<EffectComparisonGenerator.Variant>();
        if (all) {
            int compare = console.readMenuChoice("Comparison settings", 3, "Preferred settings", "Randomized settings",
                    "Weak / preferred / strong artistic examples");
            SamplingPolicy samplingPolicy = compare == 2 ? readSamplingPolicy(false) : SamplingPolicy.EXACT_PREFERRED;
            long samplingSeed = console.readLong("Sampling seed", ThreadLocalRandom.current().nextLong());
            long rendererSeed = console.readLong("Renderer seed", ThreadLocalRandom.current().nextLong());
            int variantCount = EFFECTS.length * (compare == 3 ? 3 : 1);
            for (int variantIndex = 0; variantIndex < variantCount; variantIndex++) {
                int level = compare == 3 ? variantIndex % 3 : 1;
                int effectIndex = compare == 3 ? variantIndex / 3 : variantIndex;
                var parameterPolicy = EFFECTS[effectIndex];
                String label = parameterPolicy.getName() + (compare == 3
                        ? " / " + List.of("Weak", "Preferred", "Strong").get(level) : "");
                Strength artisticTarget = compare == 3 && level != 1
                        ? (level == 2 ? Strength.STRONG : Strength.WEAK) : null;
                var entry = createComparisonEntry(parameterPolicy,
                        samplingPolicy, samplingSeed + effectIndex, rendererSeed + effectIndex,
                        List.of(0.0), ActivationCurve.FULL_ACTIVATION, artisticTarget);
                variants.add(new EffectComparisonGenerator.Variant(label,
                        new Recipe("source", new EffectStack(List.of(entry)), duration, List.of())));
            }
        } else {
            int variantCount = console.readInteger("Number of comparison variants", animated ? 1 : 3, 1, Integer.MAX_VALUE);
            ExportLimits.checkFrames(variantCount);
            for (int variantIndex = 0; variantIndex < variantCount; variantIndex++) {
                System.out.println("\nVariant " + (variantIndex + 1));
                int trackCount = console.readInteger("Number of effects", 1, 1, Integer.MAX_VALUE);
                String label = console.ask("Label", "Variant " + (variantIndex + 1));
                var entries = new ArrayList<EffectStackEntry<?>>();
                for (int trackIndex = 0; trackIndex < trackCount; trackIndex++) {
                    var parameterPolicy = readEffectPolicyWithRandom(EFFECTS.length + 1);
                    var samplingPolicy = readSamplingPolicy(true);
                    long samplingSeed = console.readLong("Sampling seed", ThreadLocalRandom.current().nextLong());
                    long rendererSeed = console.readLong("Renderer seed", ThreadLocalRandom.current().nextLong());
                    List<Double> times = animated && console.readBoolean("Vary generated parameters over time?", false)
                            ? List.of(0.0, duration / 2, duration) : List.of(0.0);
                    ActivationCurve activation = animated ? chooseActivationCurve(duration) : ActivationCurve.FULL_ACTIVATION;
                    entries.add(createComparisonEntry(parameterPolicy,
                            samplingPolicy, samplingSeed, rendererSeed, times, activation, null));
                }
                variants.add(new EffectComparisonGenerator.Variant(label,
                        new Recipe("source", new EffectStack(entries), duration, List.of())));
            }
        }
        return List.copyOf(variants);
    }

    /**
     * Creates a typed generated occurrence directly; the resolved recipe contains all parameters.
     * @param parameterPolicy typed ordinary-effect policy
     * @param samplingPolicy artistic sampling policy
     * @param samplingSeed independent parameter seed
     * @param rendererSeed deterministic renderer seed
     * @param times actual event-local keyframe times
     * @param activation native-strength curve
     * @param artisticTarget optional weak or strong example selection, otherwise null
     * @param <P> effect-specific parameter type
     * @return resolved effect occurrence ready for the recipe
     */
    private static <P> EffectStackEntry<P> createComparisonEntry(EffectParameterPolicy<P> parameterPolicy,
            SamplingPolicy samplingPolicy, long samplingSeed,
            long rendererSeed, List<Double> times, ActivationCurve activation, Strength artisticTarget) {
        var options = new SamplingOptions(samplingPolicy);
        var trajectory = artisticTarget == null
                ? parameterPolicy.createParameterTrajectory(samplingSeed, options, times, InterpolationMode.SMOOTH)
                : parameterPolicy.createParameterTrajectory(List.of(new Keyframe<>(0,
                        ArtisticExampleParameterGenerator.generate(parameterPolicy.getDefinition(), artisticTarget), InterpolationMode.SMOOTH)));
        return new EffectStackEntry<>(rendererSeed, 0, trajectory, EffectRegion.FULL_IMAGE, 0, activation);
    }

    /**
     * Prompts for a comparison activation preset or a custom curve.
     * @param duration finite positive animation duration in seconds
     * @return selected typed activation curve, without intermediate text conversion
     */
    private ActivationCurve chooseActivationCurve(double duration) {
        int preset = console.readMenuChoice("Activation", 4, "Constant", "Fade in", "Fade out", "Fade in and out", "Intermittent bursts", "Custom keyframes");
        return switch (preset) {
            case 1 -> ActivationCurve.FULL_ACTIVATION;
            case 2 -> ActivationCurve.createFadeIn(0, duration);
            case 3 -> ActivationCurve.createFadeOut(0, duration);
            case 4 -> ActivationCurve.createFadeInHoldFadeOut(0, duration * FADE_IN_END_FRACTION,
                    duration * FADE_OUT_START_FRACTION, duration);
            case 5 -> new ActivationCurve(List.of(
                    new Keyframe<>(0, 0.0, InterpolationMode.HOLD),
                    new Keyframe<>(duration * FIRST_BURST_START_FRACTION, 1.0, InterpolationMode.HOLD),
                    new Keyframe<>(duration * FIRST_BURST_END_FRACTION, 0.0, InterpolationMode.HOLD),
                    new Keyframe<>(duration * SECOND_BURST_START_FRACTION, 1.0, InterpolationMode.HOLD),
                    new Keyframe<>(duration * SECOND_BURST_END_FRACTION, 0.0, InterpolationMode.HOLD)));
            case 6 -> readCustomActivationCurve(duration);
            default -> throw new AssertionError(preset);
        };
    }

    /**
     * Reads explicit activation targets, enforcing increasing times within the animation.
     * @param duration finite positive animation duration in seconds
     * @return immutable typed curve containing the caller's chosen strengths and transitions
     */
    private ActivationCurve readCustomActivationCurve(double duration) {
        int count = console.readInteger("Number of activation keyframes", 3, 1, Integer.MAX_VALUE);
        var keys = new ArrayList<Keyframe<Double>>();
        double previous = -1;
        for (int index = 0; index < count; index++) {
            double time = console.readDecimal("Key " + (index + 1) + " time (s)", count == 1 ? 0 : duration * ((double) index / (count - 1)), 0, duration);
            while (time <= previous) time = console.readDecimal("Time must increase (s)", duration, Math.nextUp(previous), duration);
            previous = time;
            double strength = console.readDecimal("Strength (%)", index == 0 ? 0 : 100, 0, 100) / 100;
            int transition = console.readMenuChoice("Transition to next key", 2, "Linear", "Smooth", "Hold");
            keys.add(new Keyframe<>(time, strength,
                    List.of(InterpolationMode.LINEAR, InterpolationMode.SMOOTH, InterpolationMode.HOLD).get(transition - 1)));
            if (time == duration && index < count - 1) {
                throw new IllegalArgumentException("More keyframes were requested after the animation endpoint");
            }
        }
        return new ActivationCurve(keys);
    }

    /**
     * Builds a morph-first recipe with explicit forward, hold and return keyframes.
     * Following effects use ordinary event-local timing and the chosen activation curves.
     * @return typed morph recipe, editable before export
     */
    Recipe buildMorphRecipe() {
        double duration = console.readDecimal("Forward duration (seconds)", 4, Double.MIN_VALUE, Double.MAX_VALUE);
        boolean reverse = console.readBoolean("Return to source?", true);
        double hold = reverse ? console.readDecimal("Hold target (seconds)", .5, 0, Double.MAX_VALUE) : 0;
        double back = reverse ? console.readDecimal("Return duration (seconds)", 1, Double.MIN_VALUE, Double.MAX_VALUE) : 0;
        var parameters = VoronoiMorphParameters.defaults();
        if (console.readBoolean("Customize morph settings?", false)) {
            parameters = console.readParameterRecordWithRetry(VoronoiMorphParameters.class, parameters);
        }
        var followingEffects = console.readBoolean("Add glitches to the rendered morph frames?", false)
                ? readEffectStackEntries(console.readInteger("Number of effects", 1, 1, Integer.MAX_VALUE)) : List.<EffectStackEntry<?>>of();
        if (!followingEffects.isEmpty()) {
            followingEffects = readMorphActivationCurves(followingEffects, duration, hold, back);
        }
        var configuration = new VoronoiMorphEffect.MorphConfiguration(parameters,
                "target", 0, 0, VoronoiMorphEffect.ContentMode.FIXED_IMAGE);
        long seed = console.readLong("Morph seed", ThreadLocalRandom.current().nextLong());
        var initial = new VoronoiMorphEffect.Parameters(configuration, 0);
        var destination = new VoronoiMorphEffect.Parameters(configuration, 1);
        var keyframes = new ArrayList<Keyframe<VoronoiMorphEffect.Parameters>>();
        keyframes.add(new Keyframe<>(0, initial, InterpolationMode.LINEAR));
        keyframes.add(new Keyframe<>(duration, destination,
                reverse && hold == 0 ? InterpolationMode.LINEAR : InterpolationMode.HOLD));
        if (reverse) {
            if (hold > 0) keyframes.add(new Keyframe<>(duration + hold, destination, InterpolationMode.LINEAR));
            keyframes.add(new Keyframe<>(duration + hold + back, initial, InterpolationMode.HOLD));
        }
        var trajectory = EffectParameterPolicies.VORONOI_MORPH.createParameterTrajectory(keyframes);
        var entries = new ArrayList<EffectStackEntry<?>>();
        entries.add(new EffectStackEntry<>(seed, 0, trajectory, EffectRegion.FULL_IMAGE));
        entries.addAll(followingEffects);
        return new Recipe("source", new EffectStack(entries), duration + hold + back, List.of());
    }

    /**
     * Collects shared or per-effect activation curves for the following typed effects.
     * A common immutable curve can be retained by every occurrence without copying it.
     * @param stack ordered effect configurations
     * @param forwardDurationSeconds forward journey duration in seconds
     * @param holdDurationSeconds target hold duration in seconds
     * @param returnDurationSeconds return journey duration in seconds; zero means no return
     * @return occurrences with the selected activation curves
     */
    private List<EffectStackEntry<?>> readMorphActivationCurves(List<EffectStackEntry<?>> stack,
            double forwardDurationSeconds, double holdDurationSeconds, double returnDurationSeconds) {
        double returnStartSeconds = forwardDurationSeconds + holdDurationSeconds;
        double endSeconds = returnStartSeconds + returnDurationSeconds;
        System.out.printf(Locale.ROOT, "%nTimeline: forward 0 to %.3f s", forwardDurationSeconds);
        if (returnDurationSeconds > 0) {
            System.out.printf(Locale.ROOT, ", target hold %.3f to %.3f s, return %.3f to %.3f s",
                    forwardDurationSeconds, returnStartSeconds, returnStartSeconds, endSeconds);
        }
        System.out.println(". This preset places following effects after the morph; advanced editing can change the order.");
        var sharedCurve = readMorphActivationCurve(true, forwardDurationSeconds,
                holdDurationSeconds, returnDurationSeconds);
        var updatedEntries = new ArrayList<EffectStackEntry<?>>();
        for (int index = 0; index < stack.size(); index++) {
            var previousEntry = stack.get(index);
            ActivationCurve curve;
            if (sharedCurve.isPresent()) {
                curve = sharedCurve.get();
            } else {
                System.out.println("\nTiming for effect " + (index + 1) + ": "
                        + previousEntry.trajectory().parameterPolicy().getName());
                // In individual mode the reader always returns a concrete curve.
                curve = readMorphActivationCurve(false, forwardDurationSeconds,
                        holdDurationSeconds, returnDurationSeconds).orElseThrow();
            }
            updatedEntries.add(new EffectStackEntry<>(previousEntry.seed(), previousEntry.rendererTimeOffsetSeconds(),
                    previousEntry.trajectory(), previousEntry.region(), previousEntry.startTimeSeconds(), curve));
        }
        return List.copyOf(updatedEntries);
    }

    /**
     * Reads and constructs the chosen morph activation curve, retrying when a preset
     * requires a missing playback interval. The successful construction is retained
     * rather than repeating the same validation and curve generation after selection.
     * @param shared whether the choice applies to the entire stack or a single effect
     * @param forwardDurationSeconds forward journey duration in seconds
     * @param holdDurationSeconds target hold duration in seconds
     * @param returnDurationSeconds return journey duration in seconds; zero means no return
     * @return selected curve, or empty only when shared mode requests individual timing
     */
    private Optional<ActivationCurve> readMorphActivationCurve(boolean shared, double forwardDurationSeconds,
            double holdDurationSeconds, double returnDurationSeconds) {
        while (true) {
            int selected = console.readMenuChoice("Glitch timing", 2, "Throughout (including endpoints)",
                    "During movement (clean endpoints and target hold)", "At target only",
                    "During return only (clean endpoints)", shared ? "Custom timing for each effect" : "Custom activation keyframes");
            if (selected == 5) {
                return shared ? Optional.empty() : Optional.of(readCustomActivationCurve(
                        forwardDurationSeconds + holdDurationSeconds + returnDurationSeconds));
            }
            try {
                return Optional.of(MorphActivationPresets.createActivationCurve(
                        MorphActivationPresets.Preset.values()[selected - 1], forwardDurationSeconds,
                        holdDurationSeconds, returnDurationSeconds));
            } catch (IllegalArgumentException invalid) {
                System.out.println(invalid.getMessage());
            }
        }
    }

    /**
     * Prompts for an artistic sampling policy.
     * @param preferredAllowed whether exact preferred settings are offered
     * @return selected policy
     */
    private SamplingPolicy readSamplingPolicy(boolean preferredAllowed) {
        int selected = console.readMenuChoice("Sampling policy", 1, preferredAllowed ? new String[]{"Preferred-weighted", "Uniform", "Exact preferred"} : new String[]{"Preferred-weighted", "Uniform"});
        return List.of(SamplingPolicy.PREFERRED, SamplingPolicy.UNIFORM, SamplingPolicy.EXACT_PREFERRED).get(selected - 1);
    }
    /** Selects an ordinary effect using the catalog names in the existing catalog order.
     * @param fallback one-based default menu choice
     * @return chosen ordinary effect policy
     */
    private EffectParameterPolicy<?> readEffectPolicy(int fallback) {
        return EFFECTS[console.readMenuChoice("Glitch", fallback, effectNames()) - 1];
    }

    /** Selects an ordinary effect or uses the authoritative automatic selection pool.
     * @param fallback one-based default choice
     * @return authoritative policy for the chosen or generated definition
     */
    private EffectParameterPolicy<?> readEffectPolicyWithRandom(int fallback) {
        String[] options = Arrays.copyOf(effectNames(), EFFECTS.length + 1);
        options[EFFECTS.length] = "Automatic random effect";
        int selected = console.readMenuChoice("Glitch", fallback, options);
        if (selected <= EFFECTS.length) return EFFECTS[selected - 1];
        long seed = console.readLong("Effect selection seed", ThreadLocalRandom.current().nextLong());
        return EffectParameterPolicies.findParameterPolicy(
                org.glitchlab.api.generation.EffectCatalog.selectRandomEffect(seed).getName());
    }

    /** Returns labels in menu order, derived from the authoritative effect names.
     * @return display labels for ordinary effects
     */
    private static String[] effectNames() {
        return Arrays.stream(EFFECTS).map(EffectParameterPolicy::getName).toArray(String[]::new);
    }


}
