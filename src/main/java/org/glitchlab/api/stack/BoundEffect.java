package org.glitchlab.api.stack;

import java.util.Objects;
import org.glitchlab.api.FrameEffect;

/**
 * Runtime association of a configured effect occurrence and its renderer. It is
 * retained for repeated rendering, not serialized. Both components share the same
 * parameter type; the preparation coordinator must obtain the renderer from the entry's
 * definition using its resolved references, seed and preparation settings. Equal
 * Java parameter types do not establish semantic compatibility. Ordinary API callers
 * should use the recipe coordinator rather than assembling these associations manually. Ordinary renderers can be reused across entries.
 * Prepared renderers retain only their own immutable preparation resources. Retain the
 * association for the prepared recipe lifetime; concurrent execution additionally
 * requires independent workspaces and stable input images.
 * @param <P> immutable effect parameter type
 * @param configuration configured stack occurrence, including its trajectory and clocks
 * @param renderer renderer bound to this occurrence
 */
public record BoundEffect<P>(EffectStackEntry<P> configuration, FrameEffect<P> renderer) {
    /**
     * Associates an existing renderer with its typed configuration without preparing
     * or rendering anything. The renderer must correspond to this configuration.
     * @param configuration immutable effect occurrence
     * @param renderer compatible ordinary or prepared renderer
     * @throws NullPointerException if either argument is null
     */
    public BoundEffect {
        Objects.requireNonNull(configuration, "configuration");
        Objects.requireNonNull(renderer, "renderer");
    }
}
