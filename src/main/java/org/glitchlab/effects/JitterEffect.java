package org.glitchlab.effects;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.internal.ImageSupport;
import org.glitchlab.internal.ParameterValidation;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.thresholds.JitterThresholds;
import org.glitchlab.internal.PixelCoordinates;
import org.glitchlab.internal.PixelInterpolation;
import org.glitchlab.internal.ProceduralRandom;

import java.awt.image.BufferedImage;
import java.util.Objects;

/** Moves the entire image by a random displacement that changes smoothly over time. */
public final class JitterEffect implements FrameEffect<JitterEffect.Parameters> {
    /** Inclusive lower bound of the nonnegative control rate. */
    private static final double MINIMUM_FREQUENCY_HZ = 0.0;

    // One feature represents the whole image; separate property IDs control each axis.
    /** Feature address of the whole-image displacement. */
    private static final long IMAGE_FEATURE = 0;
    /** Independent random property address for horizontal motion. */
    private static final long HORIZONTAL_MOTION = 0;
    /** Independent random property address for vertical motion. */
    private static final long VERTICAL_MOTION = 1;

    /**
     * Creates a stateless jitter effect.
     * See the developer guide, "Ordinary effects — JitterEffect".
     */
    public JitterEffect() {}

    /**
     * Shifts the image horizontally or vertically with original-pixel fallback at exposed edges,
     * or independently along both axes with opposite-edge wrapping in WRAPPED mode.
     *
     * See the developer guide, "Ordinary effects — JitterEffect".
     * @param input original image, left unchanged
     * @param parameters maximum displacement, motion frequency and mode
     * @param context renderer seed, elapsed time and optional integrated control position
     * @return a new ARGB image with the same dimensions and independent pixel storage
     * @throws NullPointerException if any argument is null
     * @throws IllegalArgumentException if the active procedural time exceeds supported precision
     */
    @Override
    public BufferedImage apply(BufferedImage input, Parameters parameters, EffectContext context) {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(context, "context");
        BufferedImage output = ImageSupport.createARGBCopy(input);

        if (parameters.maxShiftFraction() == 0) {
            return output;
        }

        int width = output.getWidth();
        int height = output.getHeight();
        boolean wrap = parameters.mode() == Mode.WRAPPED;
        double horizontalShift = 0;
        double verticalShift = 0;

        if (parameters.mode() != Mode.VERTICAL) {
            horizontalShift = calculateRandomShiftFraction(context, parameters, HORIZONTAL_MOTION) * width;
        }
        if (parameters.mode() != Mode.HORIZONTAL) {
            verticalShift = calculateRandomShiftFraction(context, parameters, VERTICAL_MOTION) * height;
        }

        // Wrapping a one-pixel axis always returns the same pixel.
        if (wrap && width == 1) {
            horizontalShift = 0;
        }
        if (wrap && height == 1) {
            verticalShift = 0;
        }
        if (horizontalShift == 0 && verticalShift == 0) {
            return output;
        }

        shiftImage(output, horizontalShift, verticalShift, wrap);
        return output;
    }

    /**
     * Calculates a signed displacement as a fraction of the corresponding image dimension.
     *
     * See the developer guide, "Ordinary effects — JitterEffect".
     * @param context renderer seed, elapsed time and optional integrated control position
     * @param parameters maximum displacement and frequency of new random motion values
     * @param propertyId random property identifier for horizontal or vertical motion
     * @return the signed fraction of the image width or height to move, bounded by
     *         plus or minus maxShiftFraction; negative moves left or up, positive moves right or down.
     *         Multiply by the corresponding image dimension to obtain the displacement in pixels.
     * @throws IllegalArgumentException if procedural time exceeds supported precision
     */
    private static double calculateRandomShiftFraction(EffectContext context, Parameters parameters, long propertyId) {
        // Jitter uses the entire accumulated control position, not a phase modulo one.
        // When frequency stops, that position stays fixed, preserving the current random offset.
        // ProceduralRandom uses Stafford's Mix13 and cubic smoothstep (see its provenance).
        double signedRandom = ProceduralRandom.smoothSignedRandomAtControlPosition(context.seed(), IMAGE_FEATURE, propertyId,
                context.calculateAccumulatedCycles(parameters.frequencyHz()));

        // The signed value permits motion in either direction.
        return parameters.maxShiftFraction() * signedRandom;
    }

    /**
     * Moves pixels using the original image colors, blending neighbors for fractional shifts.
     *
     * See the developer guide, "Ordinary effects — JitterEffect".
     * @param output independent ARGB image, modified in place
     * @param horizontalShift horizontal displacement in pixels
     * @param verticalShift vertical displacement in pixels
     * @param wrap whether sampling beyond an edge continues at the opposite edge
     */
    private static void shiftImage(BufferedImage output, double horizontalShift, double verticalShift, boolean wrap) {
        int width = output.getWidth();
        int height = output.getHeight();
        int[] destination = ImageSupport.getWritableARGBPixels(output);
        int[] source = destination.clone();

        // Reverse sampling subtracts the requested movement from every output position to find its source.
        // Floor, rather than truncation, keeps the fractional part nonnegative even for negative offsets.
        // Every pixel has the same fractional displacement, so calculate the blending weights once.
        // Long coordinates avoid overflow when adding an offset to a pixel position.
        long sourceColumnOffset = (long) Math.floor(-horizontalShift);
        long sourceRowOffset = (long) Math.floor(-verticalShift);
        double fractionX = -horizontalShift - sourceColumnOffset;
        double fractionY = -verticalShift - sourceRowOffset;

        // Bilinear interpolation: each corner's distance weight is its horizontal share times its vertical share.
        // PixelInterpolation combines these weights with the sampled pixels' opacity.
        double topLeftWeight = (1 - fractionX) * (1 - fractionY);
        double topRightWeight = fractionX * (1 - fractionY);
        double bottomLeftWeight = (1 - fractionX) * fractionY;
        double bottomRightWeight = fractionX * fractionY;

        for (int y = 0; y < height; y++) {
            long sourceY = y + sourceRowOffset;
            for (int x = 0; x < width; x++) {
                long sourceX = x + sourceColumnOffset;
                int index = y * width + x;
                int original = source[index];
                int topLeft = PixelCoordinates.getPixelWithEdgePolicy(source, width, height, sourceX, sourceY, original, wrap);

                // A whole-pixel shift copies the packed sample directly, preserving even hidden RGB
                // in fully transparent pixels. No interpolation or color rounding is needed.
                if (fractionX == 0 && fractionY == 0) {
                    destination[index] = topLeft;
                    continue;
                }

                // A fractional shift places the source position between pixels.
                // Read the next column only for a fractional horizontal shift, and the next
                // row only for a fractional vertical shift. Read the diagonal only when both
                // shifts are fractional; otherwise reuse an already-read pixel to avoid extra reads.
                int topRight = topLeft;
                int bottomLeft = topLeft;
                int bottomRight;
                if (fractionX != 0) {
                    topRight = PixelCoordinates.getPixelWithEdgePolicy(source, width, height, sourceX + 1, sourceY, original, wrap);
                }
                if (fractionY != 0) {
                    bottomLeft = PixelCoordinates.getPixelWithEdgePolicy(source, width, height, sourceX, sourceY + 1, original, wrap);
                }
                if (fractionX == 0) {
                    bottomRight = bottomLeft;
                } else if (fractionY == 0) {
                    bottomRight = topRight;
                } else {
                    bottomRight = PixelCoordinates.getPixelWithEdgePolicy(source, width, height,
                            sourceX + 1, sourceY + 1, original, wrap);
                }

                // Shared opacity-weighted bilinear interpolation; see PixelInterpolation.
                // The combined opacity determines output alpha and normalizes the visible RGB contributions.
                destination[index] = PixelInterpolation.blendFourPixels(topLeft, topRight, bottomLeft, bottomRight,
                        topLeftWeight, topRightWeight, bottomLeftWeight, bottomRightWeight);
            }
        }
    }

    /** Available movement directions and edge behavior. */
    public enum Mode {
        /** Horizontal motion; exposed samples retain the original destination color. */
        HORIZONTAL,
        /** Vertical motion; exposed samples retain the original destination color. */
        VERTICAL,
        /** Independent motion along both axes, wrapping at all image edges. */
        WRAPPED
    }

    /**
     * Settings for one jitter effect; technical limits are separate from artistic thresholds.
     *
     * @param maxShiftFraction maximum displacement relative to each active image dimension [0, 1]
     * @param frequencyHz rate of random motion control values per second (not frame rate); finite and nonnegative
     * @param mode movement direction and edge behavior
     */
    public record Parameters(
            @ParameterInfo(description = "Maximum displacement along an active dimension.",
                    unit = "fraction of image dimension",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = JitterThresholds.class,
                    artisticRange = "maxShiftFraction")
            double maxShiftFraction,
            @ParameterInfo(description = "Rate of random motion control values; zero freezes the current position.",
                    unit = "controls per second",
                    minimum = MINIMUM_FREQUENCY_HZ,
                    thresholds = JitterThresholds.class,
                    artisticRange = "frequencyHz")
            double frequencyHz,
            @ParameterInfo(description = "Direction and boundary behavior of the displacement.")
            Mode mode) {
        /**
         * Validates the displacement, frequency and mode. Zero frequency freezes the displacement at its accumulated control position (step zero for direct constant-frequency invocation).
         *
         * See the developer guide, "Ordinary effects — JitterEffect".
         * @param maxShiftFraction maximum displacement relative to each active dimension [0, 1]
         * @param frequencyHz finite, nonnegative rate of random motion control values per second
         * @param mode non-null movement mode
         * @throws IllegalArgumentException if either numeric setting is outside its technical range
         * @throws NullPointerException if mode is null
         */
        public Parameters {
            ParameterValidation.validateNormalizedValue(maxShiftFraction, "maxShiftFraction");
            if (!Double.isFinite(frequencyHz) || frequencyHz < MINIMUM_FREQUENCY_HZ) {
                throw new IllegalArgumentException("frequencyHz must be finite and nonnegative");
            }
            Objects.requireNonNull(mode, "mode");
        }
    }
}
