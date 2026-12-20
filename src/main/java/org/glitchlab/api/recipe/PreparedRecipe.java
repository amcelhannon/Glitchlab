package org.glitchlab.api.recipe;

import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Objects;
import org.glitchlab.api.EffectPipeline;
import org.glitchlab.api.stack.BoundEffect;
import org.glitchlab.api.stack.EffectStepFactory;
import org.glitchlab.internal.ImageSupport;

/**
 * Retains the caller-owned main source and one bound renderer per configured stack
 * occurrence. The coordinator alone establishes those associations. Prepared geometry
 * is reused for every render, including inactive periods; no frame history is cached.
 * Once the runtime and its resources are unreachable, they are eligible for garbage
 * collection. The runtime does not close providers or guarantee when memory is reclaimed.
 * The caller must keep the main provider usable for the runtime's entire lifetime.
 * Target providers and the source map are not retained after preparation.
 * Concurrent renders and arbitrary seeks are supported with compliant providers. The
 * provider's monitor protects retrieval and copying together, including across different
 * recipes using that same provider. Rendering occurs outside the monitor, using an
 * independent snapshot, so unrelated rendering work does not hold the provider lock.
 */
public final class PreparedRecipe {
    /** Immutable configuration used for all render calls. */
    private final Recipe recipe;
    /** Caller-owned, stable content provider for the main media. */
    private final FrameSource source;
    /** Ordered typed occurrences with their bound renderer instances. */
    private final List<BoundEffect<?>> boundEffects;
    /** Sum of retained primitive payload estimates, excluding JVM overhead. */
    private final long retainedPreparationBytes;

    /**
     * Retains the completed runtime associations. Called only by RecipeRenderer
     * after successful preparation; it never binds or reorders renderers itself.
     * @param recipe resolved recipe configuration
     * @param source corresponding main media provider
     * @param boundEffects successfully bound occurrences in recipe order
     * @param retainedPreparationBytes aggregate retained primitive payload estimate
     */
    PreparedRecipe(Recipe recipe, FrameSource source, List<BoundEffect<?>> boundEffects,
                   long retainedPreparationBytes) {
        this.recipe = recipe;
        this.source = source;
        this.boundEffects = List.copyOf(boundEffects);
        this.retainedPreparationBytes = retainedPreparationBytes;
    }

    /** Exposes the resolved configuration without exposing its bound renderers.
     * @return immutable recipe configuration, without runtime resources
     */
    public Recipe getRecipe() { return recipe; }

    /**
     * Reports the sum of per-occurrence retained primitive array estimates, including
     * effects that are inactive at the requested render time. The bound renderers remain
     * retained for future seeks. This excludes provider storage, object and array headers,
     * temporary preparation allocations and per-render workspaces; it is not measured heap usage.
     * @return sum of the prepared occurrences' retained byte estimates
     */
    public long getRetainedPreparationBytes() { return retainedPreparationBytes; }

    /**
     * Renders output time zero, including ordinary still-image recipes.
     * @return independently owned ARGB frame
     */
    public BufferedImage renderFirstFrame() { return renderFrameAtTime(0); }

    /**
     * Resolves main media time separately from effect time and executes the bound
     * stack in order through the common pipeline. No preparation is repeated.
     * @param outputTimeSeconds time within the inclusive recipe duration
     * @return independently owned same-sized ARGB frame
     * @throws IllegalArgumentException if the requested time is invalid
     * @throws IllegalStateException if the provider returns inconsistent content dimensions
     */
    public BufferedImage renderFrameAtTime(double outputTimeSeconds) {
        return renderBoundStackAtTime(recipe, source, boundEffects, outputTimeSeconds);
    }

    /**
     * Shared capture and final-render path. During preparation, boundEffects contains
     * only the earlier occurrences; after preparation it contains the full stack.
     * @param recipe configuration supplying the source clock
     * @param source main media provider
     * @param boundEffects ordered earlier or complete bound stack
     * @param outputTimeSeconds output time for source scheduling and effect evaluation
     * @return independent pipeline output
     */
    static BufferedImage renderBoundStackAtTime(Recipe recipe, FrameSource source,
                                     List<BoundEffect<?>> boundEffects, double outputTimeSeconds) {
        double sourcePlaybackTime = recipe.calculateSourceTimeAtOutputTime(outputTimeSeconds);
        double mediaTime = source.durationSeconds() == 0 ? 0 : sourcePlaybackTime;
        var steps = EffectStepFactory.createBoundEffectStepsAtTime(boundEffects, outputTimeSeconds);
        BufferedImage frame = captureSourceFrame(source, mediaTime);
        // Retrieval already produced an independent image; avoid copying an empty pipeline twice.
        return steps.isEmpty() ? frame : EffectPipeline.apply(frame, steps);
    }

    /**
     * Copies a provider frame before releasing its monitor. Synchronizing only the
     * frameAt call would leave a reused buffer vulnerable during the subsequent copy.
     * No mutable provider image escapes this method. A custom provider may reuse a
     * buffer even when its duration is zero, so neither duration nor ARGB format proves
     * ownership. The built-in still provider already returns an independent copy; the
     * generic path deliberately copies it again rather than adding a second ownership
     * contract or special-case provider type. The empty-stack path avoids a further copy.
     * The monitor protects only cooperating access to the same provider instance, not
     * unsynchronized external writes or independent providers sharing mutable storage.
     * @param source compliant provider with stable dimensions and duration
     * @param mediaTimeSeconds valid inclusive provider time
     * @return independently owned TYPE_INT_ARGB snapshot
     * @throws IllegalArgumentException if media time is outside the provider duration
     * @throws IllegalStateException if returned image dimensions do not match the declaration
     * @throws NullPointerException if the provider returns null
     */
    static BufferedImage captureSourceFrame(FrameSource source, double mediaTimeSeconds) {
        synchronized (source) {
            if (!Double.isFinite(mediaTimeSeconds) || mediaTimeSeconds < 0
                    || mediaTimeSeconds > source.durationSeconds()) {
                throw new IllegalArgumentException("Media time is outside the source duration");
            }
            BufferedImage frame = Objects.requireNonNull(source.frameAt(mediaTimeSeconds), "source frame");
            if (frame.getWidth() != source.width() || frame.getHeight() != source.height()) {
                throw new IllegalStateException("Frame dimensions differ from the source declaration");
            }
            return ImageSupport.createARGBCopy(frame);
        }
    }
}
