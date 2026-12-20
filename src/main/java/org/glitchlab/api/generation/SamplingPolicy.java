package org.glitchlab.api.generation;

/** Selection policy for artistic parameter ranges and categorical preferences. */
public enum SamplingPolicy {
    /** Uniform numeric and categorical selection, ignoring weighted preferences. */
    UNIFORM,

    /** Triangular numeric selection when a mode exists, and weighted categorical selection. */
    PREFERRED,

    /** Deterministic preferred values or documented fallbacks; no random draws. */
    EXACT_PREFERRED
}
