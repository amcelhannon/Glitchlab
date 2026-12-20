package org.glitchlab.thresholds;

import org.glitchlab.effects.JitterEffect.Mode;
import java.util.OptionalDouble;

/** Existing human-approved jitter settings, separate from technical parameter limits. */
public record JitterThresholds() {
    private static final double MINIMUM_MAX_SHIFT_FRACTION = .01;
    private static final double PREFERRED_MAX_SHIFT_FRACTION = .03;
    private static final double MAXIMUM_MAX_SHIFT_FRACTION = .08;
    private static final double MINIMUM_FREQUENCY_HZ = 2;
    private static final double PREFERRED_FREQUENCY_HZ = 4;
    private static final double MAXIMUM_FREQUENCY_HZ = 8;
    private static final Mode PREFERRED_MODE = Mode.HORIZONTAL;

    /**
     * The renderer multiplies this fraction by the corresponding active axis length.
     * See the developer guide, "Ordinary effects — JitterThresholds".
     * @return artistic range for maximum displacement relative to each active image dimension [0, 1]
     */
    public DoubleRange maxShiftFraction() {
        return new DoubleRange(MINIMUM_MAX_SHIFT_FRACTION, OptionalDouble.of(PREFERRED_MAX_SHIFT_FRACTION),
                MAXIMUM_MAX_SHIFT_FRACTION);
    }

    /**
     * Frequency controls the rate of new random motion control values, not the frame rate
     * or movement distance. Zero is valid manually and freezes the displacement.
     * @return artistic control-value frequency range in hertz
     */
    public DoubleRange frequencyHz() {
        return new DoubleRange(MINIMUM_FREQUENCY_HZ, OptionalDouble.of(PREFERRED_FREQUENCY_HZ), MAXIMUM_FREQUENCY_HZ);
    }

    /**
     * Horizontal and vertical modes use original-pixel fallback; wrapped mode moves along both axes.
     * @return preferred movement mode; all three modes remain available
     */
    public Mode preferredMode() {
        return PREFERRED_MODE;
    }
}
