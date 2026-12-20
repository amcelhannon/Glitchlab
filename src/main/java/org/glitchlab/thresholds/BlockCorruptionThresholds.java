package org.glitchlab.thresholds;

import org.glitchlab.effects.BlockCorruptionEffect.Mode;
import java.util.OptionalDouble;

/** Existing human-approved artistic settings for block corruption, separate from technical limits. */
public record BlockCorruptionThresholds() {
    private static final double MINIMUM_BLOCK_SIZE_FRACTION = .05;
    private static final double PREFERRED_BLOCK_SIZE_FRACTION = .10;
    private static final double MAXIMUM_BLOCK_SIZE_FRACTION = .25;
    private static final double MINIMUM_BLOCK_ACTIVATION_PROBABILITY = .10;
    private static final double PREFERRED_BLOCK_ACTIVATION_PROBABILITY = .30;
    private static final double MAXIMUM_BLOCK_ACTIVATION_PROBABILITY = .75;
    private static final double MINIMUM_MAX_SHIFT_FRACTION = .05;
    private static final double PREFERRED_MAX_SHIFT_FRACTION = .20;
    private static final double MAXIMUM_MAX_SHIFT_FRACTION = .50;
    private static final Mode PREFERRED_MODE = Mode.MIXED;

    /**
     * The renderer rounds the requested side to whole pixels, with a minimum of one pixel.
     * Edge blocks may be narrower or shorter.
     * See the developer guide, "Ordinary effects — BlockCorruptionThresholds".
     * @return artistic range for square block side relative to image height (0, 1]
     */
    public DoubleRange blockSizeFraction() {
        return new DoubleRange(MINIMUM_BLOCK_SIZE_FRACTION, OptionalDouble.of(PREFERRED_BLOCK_SIZE_FRACTION),
                MAXIMUM_BLOCK_SIZE_FRACTION);
    }

    /**
     * Repetition uses one decision for both blocks when a common source is possible;
     * all other cases use individual block decisions. This is not an image-area guarantee.
     * See the developer guide, "Ordinary effects — BlockCorruptionThresholds".
     * @return artistic activation probability range [0, 1]
     */
    public DoubleRange blockActivationProbability() {
        return new DoubleRange(MINIMUM_BLOCK_ACTIVATION_PROBABILITY,
                OptionalDouble.of(PREFERRED_BLOCK_ACTIVATION_PROBABILITY), MAXIMUM_BLOCK_ACTIVATION_PROBABILITY);
    }

    /**
     * The same fraction is applied to width and height independently, rounded down
     * to a whole-pixel limit for each axis. Source bounds may further reduce displacement.
     * See the developer guide, "Ordinary effects — BlockCorruptionThresholds".
     * @return artistic range for maximum axis-relative displacement [0, 1]
     */
    public DoubleRange maxShiftFraction() {
        return new DoubleRange(MINIMUM_MAX_SHIFT_FRACTION, OptionalDouble.of(PREFERRED_MAX_SHIFT_FRACTION),
                MAXIMUM_MAX_SHIFT_FRACTION);
    }

    /** Supplies the preferred mode without restricting manual selection.
     * @return preferred corruption mode; all four modes remain available
     */
    public Mode preferredMode() {
        return PREFERRED_MODE;
    }
}
