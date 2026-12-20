package org.glitchlab.api.stack;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.generation.EffectParameterPolicy;
import org.glitchlab.api.generation.ParameterTrajectory;

/**
 * Immutable ordered snapshot of configured effects. Adding an effect returns a new
 * stack. Constant and animated parameters use the same typed trajectory model;
 * constant parameters do not freeze intrinsic renderer motion.
 * @param entries ordered effect configurations; empty means no effects
 */
public record EffectStack(List<EffectStackEntry<?>> entries) {
    /** Copies the supplied entries so later edits to the caller's list cannot change this stack. */
    public EffectStack { entries = List.copyOf(entries); }

    /** Creates an empty stack. */
    public EffectStack() { this(List.of()); }

    /**
     * Appends constant settings with a fresh stored seed, full-image region and full activation.
     * Constant settings do not freeze intrinsic motion.
     * @param <P> effect parameter type
     * @param effect authoritative parameter policy
     * @param parameters technically valid constant settings
     * @return new stack with the configured effect appended
     * @throws IllegalArgumentException if the parameters are invalid
     */
    public <P> EffectStack addConstantEffect(EffectParameterPolicy<P> effect, P parameters) {
        return addAnimatedEffect(effect.createConstantTrajectory(parameters));
    }

    /**
     * Appends a typed trajectory with a fresh stored seed, full-image region and full activation
     * from time zero. The trajectory already identifies its effect policy.
     * @param <P> effect parameter type
     * @param trajectory configured parameter values over time
     * @return new stack with the configured effect appended
     * @throws NullPointerException if the trajectory is null
     */
    public <P> EffectStack addAnimatedEffect(ParameterTrajectory<P> trajectory) {
        return addConfiguredEffect(new EffectStackEntry<>(ThreadLocalRandom.current().nextLong(),
                0, trajectory, EffectRegion.FULL_IMAGE));
    }

    /**
     * Appends a fully configured effect, retaining its seed, region, activation and clock settings.
     * @param configuredEffect immutable configuration of one effect occurrence
     * @return new stack with the supplied effect appended; this stack remains unchanged
     * @throws NullPointerException if the configured effect is null
     */
    public EffectStack addConfiguredEffect(EffectStackEntry<?> configuredEffect) {
        var result = new ArrayList<>(entries);
        result.add(Objects.requireNonNull(configuredEffect, "configuredEffect"));
        return new EffectStack(result);
    }
}
