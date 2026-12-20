package org.glitchlab.effects;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.internal.ImageSupport;
import org.glitchlab.internal.InterpolationMath;
import org.glitchlab.internal.ParameterValidation;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.thresholds.WaveDistortionThresholds;
import org.glitchlab.internal.PixelInterpolation;
import org.glitchlab.internal.ProceduralRandom;

import java.awt.image.BufferedImage;
import java.util.Objects;

/**
 * Seeded sinusoidal displacement using inverse sampling of the original image.
 * Horizontal displacement varies by row; vertical displacement varies by column.
 * When both axes are active, they are applied together, not as successive effects.
 */
public final class WaveDistortionEffect implements FrameEffect<WaveDistortionEffect.Parameters> {
    /** Inclusive lower bound of the nonnegative spatial cycle count. */
    private static final double MINIMUM_SPATIAL_CYCLES = 0.0;

    /** Converts one complete cycle to the angular argument of sine. */
    private static final double RADIANS_PER_CYCLE = 2 * Math.PI;

    // Preserve the original logical random addresses (see ProceduralRandom and the README mathematical attributions).
    /** Feature address of the whole-image wave. */
    private static final long WAVE_FEATURE_ID = 0;
    /** Seeded property address of the horizontal wave phase. */
    private static final long HORIZONTAL_PHASE_PROPERTY_ID = 0;
    /** Independent seeded property address of the vertical wave phase. */
    private static final long VERTICAL_PHASE_PROPERTY_ID = 1;

    /**
     * Creates a stateless wave renderer.
     * See the developer guide, "Ordinary effects — WaveDistortionEffect".
     */
    public WaveDistortionEffect() {}

    /**
     * Displaces pixels by a sinusoidal field and samples fractional positions with
     * opacity-weighted bilinear interpolation. Retained edges leave the destination
     * unchanged if either source coordinate is outside the image; wrapped edges
     * sample across opposite sides. Zero amplitude returns an exact copy.
     * See the developer guide, "Ordinary effects — WaveDistortionEffect".
     * @param input original image, not modified
     * @param parameters amplitude, spatial cycles, signed phase rate, axes and edge policy
     * @param context renderer seed, elapsed time and optional integrated cycles
     * @return independently allocated TYPE_INT_ARGB image of the same dimensions
     * @throws NullPointerException if any argument is null
     * @throws IllegalArgumentException if active elapsed phase exceeds supported precision
     */
    @Override
    public BufferedImage apply(BufferedImage input, Parameters parameters, EffectContext context) {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(context, "context");
        BufferedImage output = ImageSupport.createARGBCopy(input);
        if (parameters.amplitudeFraction() == 0) {
            return output;
        }

        int width = output.getWidth();
        int height = output.getHeight();
        boolean horizontal = parameters.axis() != Axis.VERTICAL && width > 1;
        boolean vertical = parameters.axis() != Axis.HORIZONTAL && height > 1;
        if (!horizontal && !vertical) {
            return output;
        }

        double elapsedCycles = context.calculateAccumulatedCycles(parameters.temporalFrequencyHz());
        if (!Double.isFinite(elapsedCycles) || Math.abs(elapsedCycles) >= InterpolationMath.DOUBLE_FRACTIONAL_PRECISION_LIMIT) {
            throw new IllegalArgumentException("Wave phase exceeds supported precision");
        }

        // Displacement is constant along each row or column. Evaluate the sine only
        // once per such line, rather than once per pixel.
        double[] horizontalOffsets = horizontal ? calculateAxisDisplacements(height, width, parameters,
                context, elapsedCycles, HORIZONTAL_PHASE_PROPERTY_ID) : null;
        double[] verticalOffsets = vertical ? calculateAxisDisplacements(width, height, parameters,
                context, elapsedCycles, VERTICAL_PHASE_PROPERTY_ID) : null;
        boolean wrap = parameters.edgeBehavior() == EdgeBehavior.WRAPPED;
        int[] destination = ImageSupport.getWritableARGBPixels(output);
        int[] source = destination.clone();

        // Reverse the displacement to locate the original sample for each output pixel.
        // Both axes use destination coordinates and the same unmodified source array.
        for (int y = 0; y < height; y++) {
            double shiftX = horizontal ? horizontalOffsets[y] : 0;
            for (int x = 0; x < width; x++) {
                double sourceX = x - shiftX;
                double sourceY = y - (vertical ? verticalOffsets[x] : 0);
                if (!wrap && (sourceX < 0 || sourceX > width - 1
                        || sourceY < 0 || sourceY > height - 1)) {
                    continue;
                }
                destination[y * width + x] = sampleDisplacedPixel(source, width, height, sourceX, sourceY, wrap);
            }
        }
        return output;
    }

    /**
     * Precomputes one sinusoidal displacement per row or column in the perpendicular dimension.
     * See the developer guide, "Ordinary effects — WaveDistortionEffect".
     * @param count number of rows or columns over which the wave varies
     * @param extent size of the displaced axis in pixels
     * @param parameters normalized amplitude and spatial cycle count
     * @param context effect context supplying the seed
     * @param elapsedCycles signed elapsed phase in cycles, within the supported precision range
     * @param phasePropertyId original random property address for this axis
     * @return array of signed displacements in pixels, indexed by row or column
     */
    private static double[] calculateAxisDisplacements(int count, int extent, Parameters parameters,
                                             EffectContext context, double elapsedCycles, long phasePropertyId) {
        double[] offsets = new double[count];
        // A sine repeats every cycle. Reduce spatial and elapsed phase separately
        // before adding the seed phase, preserving the original signed remainder.
        // Zero current frequency does not imply zero accumulated cycles: scheduled
        // motion can stop at any phase. The seeded offset is always retained.
        double phase = ProceduralRandom.stableRandom(context.seed(), WAVE_FEATURE_ID, phasePropertyId)
                - elapsedCycles % 1;
        double amplitude = parameters.amplitudeFraction() * extent;
        for (int i = 0; i < count; i++) {
            // Divide by the full dimension, not count - 1; the last sample is before the far edge.
            double spatialPhase = (parameters.spatialCycles() * ((double) i / count)) % 1;
            // Conventional sine-wave formula; StrictMath provides reproducible sine evaluation.
            offsets[i] = amplitude * StrictMath.sin(RADIANS_PER_CYCLE * (spatialPhase + phase));
        }
        return offsets;
    }

    /**
     * Samples the four neighboring pixels of a fractional source position.
     * See the developer guide, "Ordinary effects — WaveDistortionEffect".
     * @param source original packed ARGB pixels in row order
     * @param width positive image width in pixels
     * @param height positive image height in pixels
     * @param sourceX horizontal sample coordinate in pixels
     * @param sourceY vertical sample coordinate in pixels
     * @param wrap true to wrap neighbors; otherwise the caller has already rejected outside positions
     * @return sampled ARGB pixel, retaining exact integer samples including hidden RGB
     */
    private static int sampleDisplacedPixel(int[] source, int width, int height, double sourceX, double sourceY, boolean wrap) {
        // Floor selects the neighbor to the left/above, even at negative coordinates.
        long left = (long) Math.floor(sourceX);
        long top = (long) Math.floor(sourceY);
        double fractionX = sourceX - left;
        double fractionY = sourceY - top;
        int x0 = resolveSourceIndex(left, width, wrap);
        int x1 = resolveSourceIndex(left + 1, width, wrap);
        int y0 = resolveSourceIndex(top, height, wrap);
        int y1 = resolveSourceIndex(top + 1, height, wrap);
        int topLeft = source[y0 * width + x0];
        if (fractionX == 0 && fractionY == 0) {
            return topLeft;
        }

        int topRight = source[y0 * width + x1];
        int bottomLeft = source[y1 * width + x0];
        int bottomRight = source[y1 * width + x1];

        // Multiply the horizontal and vertical distance shares to get each corner's
        // weight. The shared helper also weights by opacity and preserves identical pixels.
        return PixelInterpolation.blendFourPixels(topLeft, topRight, bottomLeft, bottomRight,
                (1 - fractionX) * (1 - fractionY), fractionX * (1 - fractionY),
                (1 - fractionX) * fractionY, fractionX * fractionY);
    }

    /**
     * Resolves a neighboring integer coordinate for sampling. In retained mode,
     * clamping is only for neighbors at the boundary of an already accepted sample.
     * See the developer guide, "Ordinary effects — WaveDistortionEffect".
     * @param coordinate requested integer pixel coordinate, possibly negative
     * @param extent positive dimension in pixels
     * @param wrap true to use opposite-edge wrapping, false to clamp to the nearest edge
     * @return valid array coordinate from zero through extent - 1
     */
    private static int resolveSourceIndex(long coordinate, int extent, boolean wrap) {
        if (wrap) {
            return (int) Math.floorMod(coordinate, (long) extent);
        }
        return (int) Math.clamp(coordinate, 0, extent - 1L);
    }

    /** Axis of displacement, not the direction along which the sine varies. */
    public enum Axis {
        /** Displace pixels horizontally. */
        HORIZONTAL,
        /** Displace pixels vertically. */
        VERTICAL,
        /** Apply displacement along both axes. */
        BOTH
    }

    /** Policy for inverse samples that fall outside the original image. */
    public enum EdgeBehavior {
        /** Retain the destination pixel when sampling would leave the image. */
        RETAINED,
        /** Wrap the sample coordinate around the image. */
        WRAPPED
    }

    /**
     * Continuous sinusoidal deformation settings.
     * @param amplitudeFraction maximum displacement relative to each active axis, in [0, 1]
     * @param spatialCycles nonnegative number of waves across the perpendicular image dimension
     * @param temporalFrequencyHz finite signed phase cycles per second; positive travels down/right,
     *                            negative up/left, zero holds the accumulated phase during scheduled playback;
     *                            direct constant-zero frequency uses the seeded starting phase
     * @param axis active displacement axes
     * @param edgeBehavior retained destination pixels or wrapped sampling coordinates
     */
    public record Parameters(
            @ParameterInfo(description = "Peak wave displacement.",
                    unit = "fraction of active image dimension",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = WaveDistortionThresholds.class,
                    artisticRange = "amplitudeFraction")
            double amplitudeFraction,
            @ParameterInfo(description = "Number of wave cycles across the image.",
                    unit = "cycles per image dimension",
                    minimum = MINIMUM_SPATIAL_CYCLES, maximum = InterpolationMath.DOUBLE_FRACTIONAL_PRECISION_LIMIT, maximumInclusive = false,
                    thresholds = WaveDistortionThresholds.class,
                    artisticRange = "spatialCycles")
            double spatialCycles,
            @ParameterInfo(description = "Signed travel rate; zero holds the accumulated phase.",
                    unit = "cycles per second",
                    technicalNote = "Any finite signed value.",
                    thresholds = WaveDistortionThresholds.class,
                    artisticRange = "frequencyMagnitudeHz",
                    artisticNote = "Recommendations are magnitudes; either sign is permitted.")
            double temporalFrequencyHz,
            @ParameterInfo(description = "Axes along which the wave displaces pixels.")
            Axis axis,
            @ParameterInfo(description = "Handling of samples beyond the image boundary.")
            EdgeBehavior edgeBehavior) {
        /**
         * Validates technical limits independently of artistic preferences. Constant
         * frequency throughout an event produces constant-speed phase travel; animated frequency
         * uses the integrated cycle position supplied by the stack.
         * See the developer guide, "Ordinary effects — WaveDistortionEffect".
         * @param amplitudeFraction normalized peak displacement in [0, 1]
         * @param spatialCycles finite nonnegative cycle count below the phase precision limit
         * @param temporalFrequencyHz finite signed cycles per second
         * @param axis displacement axes
         * @param edgeBehavior edge policy
         * @throws IllegalArgumentException if a numeric value is invalid
         * @throws NullPointerException if either enum is null
         */
        public Parameters {
            ParameterValidation.validateNormalizedValue(amplitudeFraction, "amplitudeFraction");
            if (!Double.isFinite(spatialCycles) || spatialCycles < MINIMUM_SPATIAL_CYCLES || spatialCycles >= InterpolationMath.DOUBLE_FRACTIONAL_PRECISION_LIMIT) {
                throw new IllegalArgumentException("spatialCycles must be nonnegative and below 2^52");
            }
            if (!Double.isFinite(temporalFrequencyHz)) {
                throw new IllegalArgumentException("temporalFrequencyHz must be finite");
            }
            Objects.requireNonNull(axis, "axis");
            Objects.requireNonNull(edgeBehavior, "edgeBehavior");
        }
    }
}
