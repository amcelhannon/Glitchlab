package org.glitchlab.api.generation;

import java.util.Objects;
import java.util.OptionalDouble;
import org.glitchlab.api.morph.VoronoiMorphParameters;
import org.glitchlab.internal.morph.ColorAssignment;
import org.glitchlab.thresholds.DoubleRange;

/**
 * Samples the optional artistic proximity setting for a two-image Voronoi morph.
 * This class neither prepares the cell assignment nor renders frames. The caller
 * chooses all other parameters and prepares a morph once for subsequent playback.
 */
public final class VoronoiMorphSampling {
    // Sampling shares the proximity limits used by ColorAssignment.
    /** Artistic minimum, preferred and maximum spatial matching weights. */
    private static final DoubleRange PROXIMITY_RANGE = new DoubleRange(
            ColorAssignment.MIN_PROXIMITY,
            OptionalDouble.of(ColorAssignment.PREFERRED_PROXIMITY),
            ColorAssignment.MAX_PROXIMITY);

    /**
     * Prevents instantiation of this stateless sampling utility.
     * See the developer guide, "Generation and temporal mathematics — VoronoiMorphSampling".
     */
    private VoronoiMorphSampling() { }

    /**
     * Replaces only the proximity weight, using the shared numeric sampling policy.
     * Proximity weights the squared spatial-distance term in the cell assignment;
     * it is not the percentage of cells that move. Reusing the same seed and options
     * produces the same sampled weight. See the developer guide sections on
     * numeric sampling and Voronoi color assignment for the underlying mathematics.
     *
     * See the developer guide, "Generation and temporal mathematics — VoronoiMorphSampling".
     * @param baseParameters caller-selected settings to preserve, except proximity
     * @param seed parameter-sampling seed, not a frame index or playback time
     * @param options numeric selection policy; categorical probability is unused
     * @return new validated parameters with proximity in the approved artistic range
     * @throws NullPointerException if baseParameters or options is null
     */
    public static VoronoiMorphParameters createParametersWithSampledProximity(VoronoiMorphParameters baseParameters,
            long seed, SamplingOptions options) {
        Objects.requireNonNull(baseParameters, "baseParameters");
        Objects.requireNonNull(options, "options");
        double proximity = new ParameterSampler(seed, options).sampleDouble(PROXIMITY_RANGE);
        return new VoronoiMorphParameters(
                baseParameters.cellBudget(),
                baseParameters.fit(), baseParameters.strategy(), proximity,
                baseParameters.swapsPerCell(), baseParameters.attraction(),
                baseParameters.repulsion(), baseParameters.alignment());
    }
}
