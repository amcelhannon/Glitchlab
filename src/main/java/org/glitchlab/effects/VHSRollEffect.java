package org.glitchlab.effects;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.internal.ImageSupport;
import org.glitchlab.internal.InterpolationMath;
import org.glitchlab.internal.ParameterValidation;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.thresholds.VHSRollThresholds;
import org.glitchlab.internal.PixelInterpolation;
import org.glitchlab.internal.ProceduralRandom;

import java.awt.image.BufferedImage;
import java.util.Objects;

/** Simulates a vertically traveling synchronization band with wrapped source sampling. */
public final class VHSRollEffect implements FrameEffect<VHSRollEffect.Parameters> {
    // Original random address: one band and its initial phase (see ProceduralRandom).
    /** Feature address of the single rolling band. */
    private static final long BAND_FEATURE = 0;
    /** Seeded property address of the initial phase. */
    private static final long INITIAL_PHASE = 0;

    /**
     * Creates a stateless VHS roll renderer.
     * See the developer guide, "Ordinary effects — VHSRollEffect".
     */
    public VHSRollEffect() {}

    /**
     * Displaces pixels downward inside a horizontal band whose center travels vertically.
     * Both the band and sampling wrap between the top and bottom edges. Tapering changes
     * displacement, not opacity; fractional sampling moves color and alpha together.
     * Signed speed controls the band's travel direction, not the displacement direction.
     * Zero band height or displacement returns an independent unchanged copy.
     *
     * See the developer guide, "Ordinary effects — VHSRollEffect".
     * @param input original image, left unchanged
     * @param parameters normalized band height and displacement, signed speed, and edge shape
     * @param context renderer seed, elapsed time and optional integrated cycles
     * @return new TYPE_INT_ARGB image with unchanged dimensions and independent pixel storage
     * @throws NullPointerException if any argument is null
     * @throws IllegalArgumentException if active roll travel exceeds fractional phase precision
     */
    @Override
    public BufferedImage apply(BufferedImage input, Parameters parameters, EffectContext context) {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(context, "context");
        BufferedImage output = ImageSupport.createARGBCopy(input);

        if (parameters.bandHeightFraction() == 0 || parameters.shiftFraction() == 0) {
            return output;
        }

        double center = calculateBandCenter(parameters.rollCyclesPerSecond(), context);
        int width = output.getWidth();
        int height = output.getHeight();
        int[] destination = ImageSupport.getWritableARGBPixels(output);
        // Every displaced row reads the original image, never an already displaced row.
        int[] source = destination.clone();
        double halfBand = parameters.bandHeightFraction() / 2;

        for (int y = 0; y < height; y++) {
            // Measure from the center of the row on a circular vertical axis of length one.
            // The shorter of the two paths also finds bands straddling the image edges.
            double distance = Math.abs((y + 0.5) / height - center);
            distance = Math.min(distance, 1 - distance);

            // A full-height sharp band includes even the row exactly opposite its center.
            if (distance >= halfBand && parameters.bandHeightFraction() < 1) {
                continue;
            }

            double envelope = calculateDisplacementEnvelope(distance, halfBand, parameters.edgeShape());
            double shift = parameters.shiftFraction() * height * envelope;
            if (shift != 0) {
                displaceRow(source, destination, width, height, y, shift);
            }
        }
        return output;
    }

    /**
     * Calculates the band's normalized center directly from the seed and elapsed time.
     * Uses integrated travel when supplied, or the original constant-frequency product.
     * No earlier rendered frames are needed.
     * See the developer guide, "Ordinary effects — VHSRollEffect".
     * @param speed signed traversal rate in image heights per second
     * @param context renderer seed, elapsed time and optional integrated cycles
     * @return center in [0, 1), increasing downward and wrapping at the image edges
     * @throws IllegalArgumentException if elapsed travel is nonfinite or its magnitude reaches 2^52 cycles
     */
    private static double calculateBandCenter(double speed, EffectContext context) {
        double travel = context.calculateAccumulatedCycles(speed);
        if (!Double.isFinite(travel) || Math.abs(travel) >= InterpolationMath.DOUBLE_FRACTIONAL_PRECISION_LIMIT) {
            throw new IllegalArgumentException("Roll phase exceeds supported precision");
        }

        // Discard whole cycles before adding the seeded phase to avoid adding a large
        // number to a small fraction. Subtract floor (not truncation) to wrap negative travel.
        // The original random address is retained; see ProceduralRandom for Mix13 provenance.
        double phase = ProceduralRandom.stableRandom(context.seed(), BAND_FEATURE, INITIAL_PHASE) + travel % 1;
        return phase - Math.floor(phase);
    }

    /**
     * Calculates the share of peak displacement at a row inside the band.
     * See the developer guide, "Ordinary effects — VHSRollEffect".
     * @param distance shortest circular distance from the band center, in image heights
     * @param halfBand positive half-height of the band, in image heights
     * @param shape requested sharp or tapered displacement profile
     * @return displacement multiplier in [0, 1]
     */
    private static double calculateDisplacementEnvelope(double distance, double halfBand, EdgeShape shape) {
        if (shape == EdgeShape.SHARP) {
            return 1;
        }

        // Standard raised-cosine taper: cosine decreases from 1 to -1 over [0, pi].
        // Rescale to [0, 1], giving full displacement at the center and zero at the edge,
        // with zero slope at both endpoints. Original implementation provenance is unknown.
        double normalizedDistance = Math.min(1, distance / halfBand);
        return 0.5 * (1 + StrictMath.cos(Math.PI * normalizedDistance));
    }

    /**
     * Reverse-samples a displaced row from the original image, wrapping vertically.
     * See the developer guide, "Ordinary effects — VHSRollEffect".
     * @param source original packed ARGB pixels in row order
     * @param destination independently allocated writable packed ARGB pixels
     * @param width image width in pixels
     * @param height image height in pixels
     * @param row destination row index in [0, height)
     * @param shift downward displacement in pixels, greater than zero and at most height
     */
    private static void displaceRow(int[] source, int[] destination, int width, int height, int row, double shift) {
        // To move content down, read from above the destination. Floor selects the
        // upper neighbor even for negative coordinates; the fractional part is the lower neighbor's weight.
        double sourceY = row - shift;
        long top = (long) Math.floor(sourceY);
        double bottomWeight = sourceY - top;

        // Wrap once per row rather than invoking a per-pixel coordinate helper.
        // Math.floorMod returns nonnegative indices even when the source row is negative.
        int topStart = (int) Math.floorMod(top, (long) height) * width;
        int bottomStart = (int) Math.floorMod(top + 1, (long) height) * width;
        int destinationStart = row * width;

        if (bottomWeight == 0 || topStart == bottomStart) {
            // Exact source rows (including one-row images) retain all packed bits.
            System.arraycopy(source, topStart, destination, destinationStart, width);
        } else {
            for (int x = 0; x < width; x++) {
                // Shared opacity-weighted interpolation prevents hidden RGB bleeding into visible colors.
                destination[destinationStart + x] = PixelInterpolation.blendTwoPixels(
                        source[topStart + x], source[bottomStart + x], bottomWeight);
            }
        }
    }

    /** Shape of the displacement envelope, not an opacity mask. */
    public enum EdgeShape {
        /** Apply the displacement without tapering at the band edges. */
        SHARP,
        /** Fade the displacement near the band edges. */
        TAPERED
    }

    /**
     * Settings for a vertically displaced synchronization band.
     * @param bandHeightFraction band height relative to image height, in [0, 1]
     * @param shiftFraction maximum downward displacement relative to image height, in [0, 1]
     * @param rollCyclesPerSecond finite signed band traversal rate in image heights per second;
     *                            positive travels down, negative travels up, zero holds the current position (seeded position for direct constant-frequency invocation)
     * @param edgeShape sharp or smoothly tapered displacement profile
     */
    public record Parameters(
            @ParameterInfo(description = "Height of the traveling distortion band.",
                    unit = "fraction of image height",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = VHSRollThresholds.class,
                    artisticRange = "bandHeightFraction")
            double bandHeightFraction,
            @ParameterInfo(description = "Peak downward displacement.",
                    unit = "fraction of image height",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = VHSRollThresholds.class,
                    artisticRange = "shiftFraction")
            double shiftFraction,
            @ParameterInfo(description = "Signed traversal rate of the band; zero holds its position.",
                    unit = "cycles per second",
                    technicalNote = "Any finite signed value.",
                    thresholds = VHSRollThresholds.class,
                    artisticRange = "frequencyMagnitudeHz",
                    artisticNote = "Recommendations are magnitudes; either sign is permitted.")
            double rollCyclesPerSecond,
            @ParameterInfo(description = "Displacement profile at the band edges.")
            EdgeShape edgeShape) {
        /**
         * Validates technical parameter limits independently of the artistic threshold ranges.
         * See the developer guide, "Ordinary effects — VHSRollEffect".
         * @param bandHeightFraction normalized band height in [0, 1]
         * @param shiftFraction normalized peak downward displacement in [0, 1]
         * @param rollCyclesPerSecond finite signed traversal rate in cycles per second
         * @param edgeShape displacement profile
         * @throws IllegalArgumentException if either fraction is invalid or the speed is nonfinite
         * @throws NullPointerException if edgeShape is null
         */
        public Parameters {
            ParameterValidation.validateNormalizedValue(bandHeightFraction, "bandHeightFraction");
            ParameterValidation.validateNormalizedValue(shiftFraction, "shiftFraction");
            if (!Double.isFinite(rollCyclesPerSecond)) {
                throw new IllegalArgumentException("Roll speed must be finite");
            }
            Objects.requireNonNull(edgeShape, "edgeShape");
        }
    }
}
