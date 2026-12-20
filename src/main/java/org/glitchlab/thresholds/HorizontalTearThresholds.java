package org.glitchlab.thresholds;

import java.util.List;
import java.util.OptionalDouble;
import java.util.OptionalInt;

import org.glitchlab.effects.HorizontalTearEffect.DisplacementProfile;

/**
 * Artistic settings for default and random horizontal tears.
 * These ranges do not restrict mathematically valid manual settings.
 * The parameter generator selects values; this record only describes preferences.
 */
public record HorizontalTearThresholds() {

    // Original approved minimum, preferred and maximum values, in that order.
    private static final IntRange NOMINAL_BAND_COUNT = new IntRange(30, OptionalInt.of(60), 120);
    private static final DoubleRange TEAR_START_PROBABILITY = new DoubleRange(0.025, OptionalDouble.of(0.10), 0.20);
    private static final DoubleRange MAX_SHIFT_FRACTION = new DoubleRange(0.01, OptionalDouble.of(0.03), 0.10);
    private static final DoubleRange MAX_TEAR_HEIGHT_FRACTION =
            new DoubleRange(0.05, OptionalDouble.of(1.0 / 6), 0.50);
    private static final DisplacementProfile PREFERRED_DISPLACEMENT_PROFILE = DisplacementProfile.DECREASING;
    // Both profiles are equally likely when generating random settings.
    private static final List<DisplacementProfile> RANDOM_DISPLACEMENT_PROFILES =
            List.of(DisplacementProfile.DECREASING, DisplacementProfile.INCREASING);

    /**
     * Returns the original displacement profile for default settings.
     *
     * @return decreasing displacement from top to bottom
     */
    public DisplacementProfile preferredDisplacementProfile() {
        return PREFERRED_DISPLACEMENT_PROFILE;
    }

    /**
     * Displacement profiles available for random settings, each with equal probability.
     * The parameter generator selects one profile and stores it in the effect parameters;
     * the profile does not change during rendering.
     *
     * See the developer guide, "Ordinary effects — HorizontalTearThresholds".
     * @return immutable list of equally likely profiles, decreasing then increasing
     */
    public List<DisplacementProfile> randomDisplacementProfiles() {
        return RANDOM_DISPLACEMENT_PROFILES;
    }

    /**
     * Requested number of horizontal bands across the image height.
     * A band contains one or more pixel rows; rendering caps the count at the image height in pixels.
     *
     * @return minimum, preferred and maximum nominal band counts
     */
    public IntRange nominalBandCount() {
        return NOMINAL_BAND_COUNT;
    }

    /**
     * Probability of starting a tear at each horizontal band [0, 1].
     * Tears may overlap, so this is not the fraction of the image affected.
     *
     * @return minimum, preferred and maximum start probabilities
     */
    public DoubleRange tearStartProbability() {
        return TEAR_START_PROBABILITY;
    }

    /**
     * Maximum sideways displacement as a fraction of image width [0, 1].
     * The actual shift may be smaller and can vary over time.
     *
     * @return minimum, preferred and maximum displacement fractions
     */
    public DoubleRange maxShiftFraction() {
        return MAX_SHIFT_FRACTION;
    }

    /**
     * Nominal maximum tear height as a fraction of image height [0, 1].
     * Positive values allow at least one whole band, so rounding may exceed this fraction.
     * The preferred fraction is exactly one sixth of the image height.
     *
     * @return minimum, preferred and maximum tear-height fractions
     */
    public DoubleRange maxTearHeightFraction() {
        return MAX_TEAR_HEIGHT_FRACTION;
    }
}
