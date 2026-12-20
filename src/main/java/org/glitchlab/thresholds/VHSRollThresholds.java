package org.glitchlab.thresholds;

import org.glitchlab.effects.VHSRollEffect.EdgeShape;

import java.util.OptionalDouble;

/**
 * Human-approved artistic settings for VHS Roll, used by default and random
 * parameter selection. These ranges do not restrict technically valid manual settings.
 */
public record VHSRollThresholds() {
    private static final double MINIMUM_BAND_HEIGHT_FRACTION = .10;
    private static final double PREFERRED_BAND_HEIGHT_FRACTION = .25;
    private static final double MAXIMUM_BAND_HEIGHT_FRACTION = .50;
    private static final double MINIMUM_SHIFT_FRACTION = .03;
    private static final double PREFERRED_SHIFT_FRACTION = .12;
    private static final double MAXIMUM_SHIFT_FRACTION = .25;
    private static final double MINIMUM_FREQUENCY_MAGNITUDE_HZ = .15;
    private static final double PREFERRED_FREQUENCY_MAGNITUDE_HZ = .50;
    private static final double MAXIMUM_FREQUENCY_MAGNITUDE_HZ = 1.25;
    private static final EdgeShape PREFERRED_SHAPE = EdgeShape.TAPERED;

    /**
     * The band is centered on a circular vertical axis and may straddle the top and
     * bottom edges. Zero height is also valid manually and produces no displacement.
     * See the developer guide, "Ordinary effects — VHSRollThresholds".
     * @return artistic range for band height relative to image height [0, 1]
     */
    public DoubleRange bandHeightFraction() {
        return new DoubleRange(MINIMUM_BAND_HEIGHT_FRACTION,
                OptionalDouble.of(PREFERRED_BAND_HEIGHT_FRACTION), MAXIMUM_BAND_HEIGHT_FRACTION);
    }

    /**
     * Peak downward displacement; the tapered shape reduces displacement away
     * from the band center. Zero displacement is valid manually and leaves the image unchanged.
     * See the developer guide, "Ordinary effects — VHSRollThresholds".
     * @return artistic range for peak displacement relative to image height [0, 1]
     */
    public DoubleRange shiftFraction() {
        return new DoubleRange(MINIMUM_SHIFT_FRACTION,
                OptionalDouble.of(PREFERRED_SHIFT_FRACTION), MAXIMUM_SHIFT_FRACTION);
    }

    /**
     * The artistic range specifies absolute traversal rate, not pixel displacement or frame rate.
     * Parameter selection may apply either sign: positive moves the band down, negative up.
     * Zero is valid manually and holds the band at its seeded position.
     * See the developer guide, "Ordinary effects — VHSRollThresholds".
     * @return artistic range for nonzero frequency magnitude in cycles per second
     */
    public DoubleRange frequencyMagnitudeHz() {
        return new DoubleRange(MINIMUM_FREQUENCY_MAGNITUDE_HZ,
                OptionalDouble.of(PREFERRED_FREQUENCY_MAGNITUDE_HZ), MAXIMUM_FREQUENCY_MAGNITUDE_HZ);
    }

    /**
     * Tapering changes the displacement profile rather than the band's opacity.
     * Both sharp and tapered profiles remain available.
     * @return preferred displacement profile
     */
    public EdgeShape preferredShape() {
        return PREFERRED_SHAPE;
    }
}
