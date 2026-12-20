package org.glitchlab.thresholds;

import java.util.OptionalDouble;
import org.glitchlab.effects.CompressionArtifactEffect.Mode;

/**
 * Artistically reviewed settings for simulated block compression, not JPEG encoding.
 * Both manual fractions accept values in [0, 1], including zero for an unchanged image.
 * The ranges below describe active artistic settings rather than all valid manual inputs.
 */
public record CompressionArtifactThresholds() {
    private static final double MINIMUM_BLOCK_SIZE_FRACTION = .02;
    private static final double PREFERRED_BLOCK_SIZE_FRACTION = .04;
    private static final double MAXIMUM_BLOCK_SIZE_FRACTION = .08;
    private static final double MINIMUM_SEVERITY = .10;
    private static final double PREFERRED_SEVERITY = .40;
    private static final double MAXIMUM_SEVERITY = 1;
    private static final Mode PREFERRED_MODE = Mode.FULL_COLOR;

    /**
     * The requested square block width scales with the shorter image dimension.
     * Rendering rounds it to whole pixels and caps it at
     * {@link org.glitchlab.effects.CompressionArtifactEffect#MAX_BLOCK_SIZE};
     * a rounded width below two pixels leaves the image unchanged.
     * See the developer guide, "Ordinary effects — CompressionArtifactThresholds".
     * @return artistic range for requested block width as a fraction of the shorter dimension
     */
    public DoubleRange blockSizeFraction() {
        return new DoubleRange(MINIMUM_BLOCK_SIZE_FRACTION,
                OptionalDouble.of(PREFERRED_BLOCK_SIZE_FRACTION), MAXIMUM_BLOCK_SIZE_FRACTION);
    }

    /**
     * Severity scales the quantization intervals used to round the transform coefficients.
     * Larger intervals generally remove more detail. This is a project-specific strength,
     * not a JPEG quality percentage.
     * @return artistic range for normalized compression strength [0, 1]
     */
    public DoubleRange severity() {
        return new DoubleRange(MINIMUM_SEVERITY, OptionalDouble.of(PREFERRED_SEVERITY), MAXIMUM_SEVERITY);
    }

    /** Supplies the full-color artistic preference.
     * @return preferred mode, which compresses both encoded luma and color differences
     */
    public Mode preferredMode() {
        return PREFERRED_MODE;
    }
}
