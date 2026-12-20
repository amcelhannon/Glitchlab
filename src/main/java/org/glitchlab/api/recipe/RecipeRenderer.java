package org.glitchlab.api.recipe;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.glitchlab.api.generation.EffectDefinition.PreparationRequest;
import org.glitchlab.api.generation.PreparationInputs;
import org.glitchlab.api.stack.BoundEffect;
import org.glitchlab.api.stack.EffectStackEntry;

/**
 * Coordinates preparation in stack order. The definition describes its reference
 * and memory requirements and binds its own typed renderer; this coordinator
 * resolves logical sources and captures the preceding stack. It knows no effect
 * names or renderer-specific algorithms, and does not retain mutable global state.
 */
public final class RecipeRenderer {
    /** Number of bytes in one binary mebibyte (2^20 bytes). */
    private static final long BYTES_PER_MIB = 1_048_576L;
    /** Default retained primitive array ceiling, not a total JVM heap guarantee. */
    public static final long DEFAULT_RETAINED_PREPARATION_BUDGET_BYTES = 256L * BYTES_PER_MIB;

    /** Prevents instantiation of this stateless preparation coordinator. */
    private RecipeRenderer() { }

    /**
     * Prepares a recipe using the default retained primitive payload budget.
     * @param recipe immutable resolved recipe
     * @param sources logical source identifiers and caller-owned content providers
     * @return independently prepared runtime for repeated rendering
     * @throws IllegalArgumentException if a reference, time or resource budget is invalid
     * @throws NullPointerException if an argument or map entry is null
     */
    public static PreparedRecipe prepareRecipe(Recipe recipe, Map<String, FrameSource> sources) {
        return prepareRecipeWithMemoryBudget(recipe, sources, configuredMemoryBudget());
    }

    /**
     * Checks all reference metadata and aggregate retained payload before reading
     * any frames. This first pass is inexpensive relative to geometry preparation and
     * prevents a late invalid reference or oversized aggregate from leaving partially
     * constructed plans. It is not a reservation of JVM heap. The second pass binds
     * each occurrence exactly once using its own initial parameters and stored seed.
     * For a prepared occurrence, capture the output of
     * only the already-bound prefix at its explicit output time; retrieve its target
     * at the specified target-media time independently of the main source clock.
     * A shallow map snapshot freezes identifier associations, not provider content.
     * Providers must honor their stable metadata and content contract throughout.
     * Failed preparation returns no partial runtime; abandoned plans become eligible
     * for garbage collection when unreferenced. No cache or eviction is used.
     * @param recipe immutable resolved recipe
     * @param sources logical source identifiers and stable caller-owned providers
     * @param maxRetainedPreparationBytes nonnegative aggregate retained primitive array budget in bytes;
     *        excludes temporary allocations, media buffers, object headers and rendering workspaces
     * @return independently prepared runtime with the complete ordered stack
     * @throws IllegalArgumentException if references, times or the budget are invalid
     * @throws NullPointerException if an argument or map entry is null
     */
    public static PreparedRecipe prepareRecipeWithMemoryBudget(
            Recipe recipe, Map<String, FrameSource> sources, long maxRetainedPreparationBytes) {
        var preflight = inspectPreparation(recipe, sources, maxRetainedPreparationBytes);
        var sourceProviders = preflight.providers();
        var source = preflight.source();
        var entries = recipe.stack().entries();
        var requests = preflight.requests();
        long retainedPreparationBytes = preflight.bytes();

        // Pass 2: the validated prefix grows one occurrence at a time. No later effect can
        // contribute to a reference capture, and each prepared renderer is constructed once.
        List<BoundEffect<?>> boundEffects = new ArrayList<>(entries.size());
        for (int i = 0; i < entries.size(); i++) {
            PreparationRequest request = requests.get(i);
            PreparationInputs inputs = null;
            if (request != null) {
                BufferedImage sourceCapture = PreparedRecipe.renderBoundStackAtTime(
                        recipe, source, boundEffects, request.captureTimeSeconds());
                BufferedImage targetCapture = PreparedRecipe.captureSourceFrame(
                        sourceProviders.get(request.targetSource()), request.targetTimeSeconds());
                inputs = new PreparationInputs(sourceCapture, targetCapture, entries.get(i).seed());
            }
            boundEffects.add(bindEffect(entries.get(i), inputs));
        }
        return new PreparedRecipe(recipe, source, boundEffects, retainedPreparationBytes);
    }

    /** Validates references, source clocks and the retained payload without reading any frames.
     * @param recipe resolved recipe
     * @param sources stable logical media bindings
     * @throws IllegalArgumentException if the metadata, references or resource limits are invalid
     */
    public static void validateRecipe(Recipe recipe, Map<String, FrameSource> sources) {
        inspectPreparation(recipe, sources, configuredMemoryBudget());
    }

    /** Reads the default per-recipe payload limit, optionally configured for the JVM.
     * @return nonnegative retained primitive-array limit in bytes
     */
    private static long configuredMemoryBudget() {
        long limit = Long.parseLong(System.getProperty("glitchlab.maxRetainedPreparationBytes",
                Long.toString(DEFAULT_RETAINED_PREPARATION_BUDGET_BYTES)));
        if (limit < 0) throw new IllegalArgumentException("Negative retained preparation budget");
        return limit;
    }

    /** Validates the complete configuration and saves the aligned preparation requests for binding.
     * @param recipe resolved recipe
     * @param sources caller-owned media providers
     * @param maxRetainedPreparationBytes aggregate payload limit
     * @return preflight data; no rendered pixels or prepared geometry
     */
    private static Preflight inspectPreparation(Recipe recipe, Map<String, FrameSource> sources,
                                               long maxRetainedPreparationBytes) {
        Objects.requireNonNull(recipe, "recipe");
        if (maxRetainedPreparationBytes < 0) {
            throw new IllegalArgumentException("Negative retained preparation budget");
        }
        Map<String, FrameSource> sourceProviders = Map.copyOf(sources);
        FrameSource source = resolveFrameSource(sourceProviders, recipe.sourceId());
        double endSourceTime = recipe.calculateSourceTimeAtOutputTime(recipe.durationSeconds());
        if (source.durationSeconds() != 0 && endSourceTime > source.durationSeconds()) {
            throw new IllegalArgumentException("Recipe playback exceeds main source duration");
        }
        List<EffectStackEntry<?>> entries = recipe.stack().entries();
        // Pass 1: validate every occurrence before any provider frame is read or geometry is allocated.
        // Keep requests aligned with stack indices; null denotes an ordinary effect.
        List<PreparationRequest> requests = new ArrayList<>(entries.size());
        long retainedPreparationBytes = 0;
        for (EffectStackEntry<?> entry : entries) {
            PreparationRequest request = createPreparationRequest(entry, source);
            requests.add(request);
            if (request == null) {
                continue;
            }
            // Validate capture against the recipe output clock, not the target media clock.
            recipe.calculateSourceTimeAtOutputTime(request.captureTimeSeconds());
            FrameSource targetProvider = resolveFrameSource(sourceProviders, request.targetSource());
            if (request.targetTimeSeconds() > targetProvider.durationSeconds()) {
                throw new IllegalArgumentException("Target reference time exceeds target source duration");
            }
            // Subtract from the validated limit first to avoid overflowing the sum.
            if (request.retainedPreparationBytes() > maxRetainedPreparationBytes - retainedPreparationBytes) {
                throw new IllegalArgumentException("Aggregate retained preparation payload budget exceeded");
            }
            retainedPreparationBytes += request.retainedPreparationBytes();
        }

        return new Preflight(sourceProviders, source, requests, retainedPreparationBytes);
    }

    /** Metadata-only result kept within the preparation coordinator.
     * @param providers stable binding snapshot
     * @param source main source
     * @param requests index-aligned requests (null entries denote ordinary effects)
     * @param bytes aggregate retained primitive payload
     */
    private record Preflight(Map<String, FrameSource> providers, FrameSource source,
                             List<PreparationRequest> requests, long bytes) { }

    /**
     * Looks up the FrameSource associated with a logical source identifier and checks its
     * declared dimensions and duration without reading a frame. Returning the validated
     * provider lets preflight use its metadata and later retrieve the correct reference content.
     * @param sourceProviders snapshot of the caller's source map
     * @param identifier required logical source identifier
     * @return the existing caller-owned FrameSource with validated metadata; no frame is read
     * @throws IllegalArgumentException if missing or if metadata is invalid
     */
    private static FrameSource resolveFrameSource(Map<String, FrameSource> sourceProviders, String identifier) {
        FrameSource provider = sourceProviders.get(identifier);
        if (provider == null) {
            throw new IllegalArgumentException("Missing source: " + identifier);
        }
        double duration = provider.durationSeconds();
        if (provider.width() < 1 || provider.height() < 1 || !Double.isFinite(duration) || duration < 0) {
            throw new IllegalArgumentException("Invalid source metadata: " + identifier);
        }
        return provider;
    }

    /**
     * Returns the preparation request for a configured occurrence using its first keyframe
     * and the main source dimensions. Ordinary occurrences require no request. The helper
     * preserves the association between the parameter type and its definition.
     * @param <P> occurrence parameter type
     * @param entry configured occurrence
     * @param source main source with validated dimensions
     * @return reference and payload requirements, or null for an ordinary effect
     */
    private static <P> PreparationRequest createPreparationRequest(EffectStackEntry<P> entry, FrameSource source) {
        var trajectory = entry.trajectory();
        var definition = trajectory.parameterPolicy().getDefinition();
        if (!definition.requiresPreparation()) {
            return null;
        }
        return definition.createPreparationRequest(trajectory.keyframes().getFirst().value(),
                source.width(), source.height());
    }

    /**
     * Binds the occurrence and preserves its parameter type and semantic association.
     * The same definition and initial keyframe are used during preflight and binding.
     * @param <P> occurrence parameter type
     * @param entry configured occurrence
     * @param inputs resolved references and seed, or null for an ordinary effect
     * @return typed runtime association
     */
    private static <P> BoundEffect<P> bindEffect(EffectStackEntry<P> entry, PreparationInputs inputs) {
        var trajectory = entry.trajectory();
        var definition = trajectory.parameterPolicy().getDefinition();
        var renderer = definition.getOrPrepareRenderer(
                trajectory.keyframes().getFirst().value(), inputs);
        return new BoundEffect<>(entry, renderer);
    }
}
