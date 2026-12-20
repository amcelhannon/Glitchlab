package org.glitchlab.api.generation;

import java.awt.image.BufferedImage;
import java.util.Objects;

/**
 * Already-resolved reference images and seed for a preparation-dependent effect.
 * The source reference supplies the composed dimensions. The target may have a
 * different size. These images are borrowed only for the synchronous binding call:
 * the preparation coordinator must keep both images stable during binding, and prepared renderers must not
 * retain their mutable storage. Source retrieval and capture scheduling occur outside
 * the effect. No recipe, pipeline or filesystem is exposed here. The seed determines
 * the reproducible preparation (for Voronoi, assignment); it is not a mutable random
 * stream or a request to generate new artistic settings. Concurrent bindings require
 * stable reference contents for the duration of each call.
 * @param sourceReference image used for source sampling and correspondence
 * @param targetReference image used for destination correspondence
 * @param preparationSeed deterministic seed for mathematical preparation
 */
public record PreparationInputs(BufferedImage sourceReference, BufferedImage targetReference,
                                long preparationSeed) {
    /**
     * Groups reference inputs without copying or preparing either image.
     * @param sourceReference nonnull source reference, borrowed during binding
     * @param targetReference nonnull destination reference, borrowed during binding
     * @param preparationSeed deterministic preparation seed
     * @throws NullPointerException if either reference is null
     */
    public PreparationInputs {
        Objects.requireNonNull(sourceReference, "sourceReference");
        Objects.requireNonNull(targetReference, "targetReference");
    }
}
