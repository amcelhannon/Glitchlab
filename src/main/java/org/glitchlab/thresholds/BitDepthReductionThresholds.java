package org.glitchlab.thresholds;

import java.util.Objects;
import java.util.OptionalInt;
import org.glitchlab.effects.BitDepthReductionEffect.Mode;

/**
 * Artistic precision ranges for automatic bit depth reduction settings.
 * Bit count is a discrete precision setting, not a pixel length or an image-size fraction.
 * Fewer retained bits produce fewer available shades and stronger reduction.
 * Manual settings accept one to eight bits in either mode, including eight-bit identity.
 */
public record BitDepthReductionThresholds() {
    private static final int MINIMUM_RGB_BITS = 2;
    private static final int MINIMUM_LUMA_BITS = 1;
    private static final int PREFERRED_BITS = 3;
    private static final int MAXIMUM_BITS = 4;
    private static final Mode PREFERRED_MODE = Mode.RGB;
    private static final boolean PREFERRED_DITHER = false;

    /**
     * Returns the artistic precision range for the selected mode, ordered by increasing bit count.
     * RGB reduction retains at least two bits per channel (four shades); luma reduction
     * permits one bit (two target brightness shades). These are inherited artistic
     * limits, not computational requirements; the original reason for the different
     * minima is undocumented.
     * See the developer guide, "Ordinary effects — BitDepthReductionThresholds".
     * @param mode RGB or luma reduction
     * @return minimum, preferred and maximum retained bits per RGB channel or for luma
     * @throws NullPointerException if mode is null
     */
    public IntRange bitsPerComponent(Mode mode) {
        Objects.requireNonNull(mode, "mode");
        int minimumBits = MINIMUM_LUMA_BITS;
        if (mode == Mode.RGB) {
            minimumBits = MINIMUM_RGB_BITS;
        }
        return new IntRange(minimumBits, OptionalInt.of(PREFERRED_BITS), MAXIMUM_BITS);
    }

    /**
     * Returns the default artistic preference for the reduction mode.
     * @return RGB; luma reduction is also available
     */
    public Mode preferredMode() {
        return PREFERRED_MODE;
    }

    /**
     * Returns the default artistic preference for ordered dithering.
     * @return false; enabling dithering is also available
     */
    public boolean preferredDither() {
        return PREFERRED_DITHER;
    }
}
