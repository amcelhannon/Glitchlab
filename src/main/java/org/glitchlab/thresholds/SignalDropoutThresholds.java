package org.glitchlab.thresholds;

import org.glitchlab.effects.SignalDropoutEffect.Mode;

import java.util.OptionalDouble;

/**
 * Human-approved artistic settings for Signal Dropout, used by default and random
 * parameter selection. These ranges do not restrict technically valid manual settings.
 */
public record SignalDropoutThresholds() {
    private static final double MINIMUM_BAND_HEIGHT_FRACTION = .025;
    private static final double PREFERRED_BAND_HEIGHT_FRACTION = .075;
    private static final double MAXIMUM_BAND_HEIGHT_FRACTION = .20;
    private static final double MINIMUM_BAND_ACTIVATION_PROBABILITY = .15;
    private static final double PREFERRED_BAND_ACTIVATION_PROBABILITY = .35;
    private static final double MAXIMUM_BAND_ACTIVATION_PROBABILITY = .75;
    private static final double MINIMUM_STRENGTH = .35;
    private static final double PREFERRED_STRENGTH = .70;
    private static final double MAXIMUM_STRENGTH = 1;
    private static final Mode PREFERRED_MODE = Mode.MIXED;

    /**
     * The renderer rounds successive ideal band boundaries to whole rows. A positive
     * height produces bands of at least one row; the final band may be shorter.
     * See the developer guide, "Ordinary effects — SignalDropoutThresholds".
     * @return artistic range for nominal band height relative to image height [0, 1]
     */
    public DoubleRange bandHeightFraction() {
        return new DoubleRange(MINIMUM_BAND_HEIGHT_FRACTION,
                OptionalDouble.of(PREFERRED_BAND_HEIGHT_FRACTION), MAXIMUM_BAND_HEIGHT_FRACTION);
    }

    /**
     * Probability of selecting each horizontal band. Selection is fixed for a given
     * seed and band geometry; a selected band may temporarily recover completely.
     * This is not a guarantee of the fraction of visibly affected pixels.
     * See the developer guide, "Ordinary effects — SignalDropoutThresholds".
     * @return artistic band activation probability range [0, 1]
     */
    public DoubleRange bandActivationProbability() {
        return new DoubleRange(MINIMUM_BAND_ACTIVATION_PROBABILITY,
                OptionalDouble.of(PREFERRED_BAND_ACTIVATION_PROBABILITY), MAXIMUM_BAND_ACTIVATION_PROBABILITY);
    }

    /**
     * Maximum fraction of the replacement gray blended into each original RGB channel.
     * The actual blend varies over time between zero and the requested strength.
     * Alpha is unchanged.
     * See the developer guide, "Ordinary effects — SignalDropoutThresholds".
     * @return artistic maximum replacement blend range [0, 1]
     */
    public DoubleRange strength() {
        return new DoubleRange(MINIMUM_STRENGTH, OptionalDouble.of(PREFERRED_STRENGTH), MAXIMUM_STRENGTH);
    }

    /**
     * Mixed mode resolves a concrete replacement appearance separately for each band.
     * All four mode settings remain available.
     * @return preferred replacement mode
     */
    public Mode preferredMode() {
        return PREFERRED_MODE;
    }
}
