package org.glitchlab.thresholds;

import org.glitchlab.effects.WaveDistortionEffect.Axis;
import org.glitchlab.effects.WaveDistortionEffect.EdgeBehavior;

import java.util.OptionalDouble;

/**
 * Human-approved artistic settings for manually selected Wave Distortion.
 * These ranges do not restrict technically valid manual settings. Wave Distortion
 * is excluded from automatic random effect selection by project decision.
 */
public record WaveDistortionThresholds() {
    private static final double MINIMUM_AMPLITUDE_FRACTION = .02;
    private static final double PREFERRED_AMPLITUDE_FRACTION = .05;
    private static final double MAXIMUM_AMPLITUDE_FRACTION = .07;
    private static final double MINIMUM_SPATIAL_CYCLES = 1;
    private static final double PREFERRED_SPATIAL_CYCLES = 2;
    private static final double MAXIMUM_SPATIAL_CYCLES = 4;
    private static final double MINIMUM_FREQUENCY_MAGNITUDE_HZ = .15;
    private static final double PREFERRED_FREQUENCY_MAGNITUDE_HZ = .50;
    private static final double MAXIMUM_FREQUENCY_MAGNITUDE_HZ = 1;
    private static final Axis PREFERRED_AXIS = Axis.HORIZONTAL;
    private static final EdgeBehavior PREFERRED_EDGE_BEHAVIOR = EdgeBehavior.RETAINED;

    /**
     * Peak displacement is scaled by width for horizontal motion and height for vertical motion.
     * Zero amplitude is also valid manually and produces an unchanged image.
     * See the developer guide, "Ordinary effects — WaveDistortionThresholds".
     * @return artistic range for peak displacement relative to each active axis [0, 1]
     */
    public DoubleRange amplitudeFraction() {
        return new DoubleRange(MINIMUM_AMPLITUDE_FRACTION,
                OptionalDouble.of(PREFERRED_AMPLITUDE_FRACTION), MAXIMUM_AMPLITUDE_FRACTION);
    }

    /**
     * The wave varies across the dimension perpendicular to the displacement axis.
     * Fractional cycle counts are permitted; zero cycles gives spatially uniform displacement.
     * See the developer guide, "Ordinary effects — WaveDistortionThresholds".
     * @return artistic range for the number of spatial cycles
     */
    public DoubleRange spatialCycles() {
        return new DoubleRange(MINIMUM_SPATIAL_CYCLES,
                OptionalDouble.of(PREFERRED_SPATIAL_CYCLES), MAXIMUM_SPATIAL_CYCLES);
    }

    /**
     * The magnitude describes phase travel, not pixel displacement or frame rate.
     * Both signs remain available; zero frequency freezes the seeded phase.
     * See the developer guide, "Ordinary effects — WaveDistortionThresholds".
     * @return artistic range for nonzero phase frequency magnitude in cycles per second
     */
    public DoubleRange frequencyMagnitudeHz() {
        return new DoubleRange(MINIMUM_FREQUENCY_MAGNITUDE_HZ,
                OptionalDouble.of(PREFERRED_FREQUENCY_MAGNITUDE_HZ), MAXIMUM_FREQUENCY_MAGNITUDE_HZ);
    }

    /**
     * Horizontal displacement varies by row. Vertical displacement and combined axes remain available.
     * @return preferred displacement axis
     */
    public Axis preferredAxis() {
        return PREFERRED_AXIS;
    }

    /**
     * Retained edges keep the destination pixel when the requested sample is outside the image.
     * Opposite-edge wrapping remains available as a manual choice.
     * @return preferred edge behavior
     */
    public EdgeBehavior preferredEdgeBehavior() {
        return PREFERRED_EDGE_BEHAVIOR;
    }
}
