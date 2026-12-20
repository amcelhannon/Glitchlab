package org.glitchlab.effects;

import org.glitchlab.api.EffectContext;
import org.glitchlab.api.FrameEffect;
import org.glitchlab.internal.ImageSupport;
import org.glitchlab.internal.ParameterValidation;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.thresholds.HorizontalTearThresholds;
import org.glitchlab.internal.PixelCoordinates;
import org.glitchlab.internal.PixelInterpolation;
import org.glitchlab.internal.ProceduralRandom;

import java.awt.image.BufferedImage;
import java.util.Objects;

/**
 * Shifts horizontal bands of pixels sideways. Each tear either begins with its largest
 * displacement and gradually approaches the original position, or does the reverse.
 * The displacement changes in steps between bands; the final band of a decreasing tear
 * still has a fraction of the maximum displacement.
 * Tear locations remain fixed while their displacement fluctuates over time.
 */
public final class HorizontalTearEffect implements FrameEffect<HorizontalTearEffect.Parameters> {

    // Separate random-property identifiers keep each band's choices repeatable and distinct.
    /** Seeded address of a candidate tear start. */
    private static final int TEAR_START_PROPERTY = 0;
    /** Seeded address of the fixed displacement magnitude. */
    private static final int BASE_SHIFT_PROPERTY = 1;
    /** Independent address of the time-varying displacement multiplier. */
    private static final int SHIFT_FLUCTUATION_PROPERTY = 2;
    /** Seeded address of a tear length. */
    private static final int TEAR_LENGTH_PROPERTY = 3;

    // Original temporal settings: four random control values per second; the shift
    // fluctuates between 80% and 100% of its base displacement without reversing direction.
    // The exact artistic selection of these values was not documented.
    /** Rate of random displacement multiplier control values per second. */
    private static final double SHIFT_FREQUENCY_HZ = 4;
    /** Minimum multiplier of the seeded displacement. */
    private static final double MINIMUM_SHIFT_MULTIPLIER = 0.8;
    /** Width of the multiplier interval above its minimum. */
    private static final double SHIFT_FLUCTUATION_RANGE = 0.2;

    /**
     * Creates a horizontal tear effect with no stored rendering state.
     * See the developer guide, "Ordinary effects — HorizontalTearEffect".
     */
    public HorizontalTearEffect() {}

    /**
     * Calculates the sideways displacement of each band, then shifts its pixel rows.
     *
     * See the developer guide, "Ordinary effects — HorizontalTearEffect".
     * @param input image to process; remains unchanged
     * @param parameters tear probability, band count and maximum dimensions
     * @param context EffectContext record [random seed, elapsed time]
     * @return new ARGB image with the same dimensions as the input
     * @throws NullPointerException if any argument is null
     */
    @Override
    public BufferedImage apply(BufferedImage input, Parameters parameters, EffectContext context) {
        Objects.requireNonNull(parameters, "parameters");
        Objects.requireNonNull(context, "context");
        BufferedImage output = ImageSupport.createARGBCopy(input);

        if (parameters.tearStartProbability() == 0 || parameters.maxShiftFraction() == 0
                || parameters.maxTearHeightFraction() == 0) {
            return output;
        }

        // Bands are groups of pixel rows. Cap their count so each contains at least one row.
        int bandCount = Math.min(output.getHeight(), parameters.nominalBandCount());
        double[] bandShifts = calculateBandShifts(parameters, context, bandCount, output.getWidth());
        applyBandShifts(input, output, bandShifts);

        return output;
    }

    /**
     * Chooses where tears start, their signed displacement and their length.
     *
     * See the developer guide, "Ordinary effects — HorizontalTearEffect".
     * @param parameters tear settings
     * @param context EffectContext record [random seed, elapsed time]
     * @param bandCount number of horizontal bands, between 1 and the image height
     * @param imageWidth full image width in pixels
     * @return sideways displacement in pixels for each band, zero for unaffected bands
     */
    private static double[] calculateBandShifts(Parameters parameters, EffectContext context,
                                                int bandCount, int imageWidth) {
        // Convert the requested height fraction to a whole number of bands.
        // Rounding and allowing at least one band can exceed the requested height
        // on small images or when there are few bands; this is not a strict pixel-height cap.
        int maxTearBands = Math.max(1, (int) Math.round(parameters.maxTearHeightFraction() * bandCount));
        double maxShiftPixels = imageWidth * parameters.maxShiftFraction();
        double[] largestBaseShiftFractionsByBand = new double[bandCount];
        double[] bandShifts = new double[bandCount];

        for (int band = 0; band < bandCount; band++) {
            // Use stable randomness (Stafford's Mix13; see ProceduralRandom) so the
            // starting locations do not change between video frames.
            if (ProceduralRandom.stableRandom(context.seed(), band, TEAR_START_PROPERTY)
                    >= parameters.tearStartProbability()) {
                continue;
            }

            // A signed random fraction [-1, 1) chooses direction and a share of the
            // maximum allowed displacement (Stafford's Mix13; see ProceduralRandom).
            double signedShiftOfMaximum = ProceduralRandom.stableSignedRandom(context.seed(), band, BASE_SHIFT_PROPERTY);
            // ProceduralRandom supplies repeatable, smooth temporal randomness using Stafford's Mix13
            // and cubic smoothstep; see its attribution and the mathematical attributions in the README.
            double fluctuation = ProceduralRandom.smoothRandom(context.seed(), band, SHIFT_FLUCTUATION_PROPERTY,
                    context.elapsedTimeSeconds(), SHIFT_FREQUENCY_HZ);
            double shiftPixels = signedShiftOfMaximum * maxShiftPixels
                    * (MINIMUM_SHIFT_MULTIPLIER + SHIFT_FLUCTUATION_RANGE * fluctuation);

            // Select a length from one band through the rounded maximum, inclusive.
            // ProceduralRandom uses Stafford's Mix13; see its source attribution.
            int tearLength = 1 + (int) (ProceduralRandom.stableRandom(context.seed(), band, TEAR_LENGTH_PROPERTY)
                    * maxTearBands);
            assignTearToBands(band, tearLength, signedShiftOfMaximum, shiftPixels, parameters.displacementProfile(),
                    largestBaseShiftFractionsByBand, bandShifts);
        }

        return bandShifts;
    }

    /**
     * Assigns increasing or decreasing displacement to a tear's bands, keeping the strongest tear at overlaps.
     *
     * See the developer guide, "Ordinary effects — HorizontalTearEffect".
     * @param startBand first affected band
     * @param tearLength intended number of affected bands, including any beyond the image
     * @param signedShiftOfMaximum signed fraction of the maximum allowed displacement [-1, 1),
     *                             before temporal fluctuation
     * @param shiftPixels signed displacement in pixels at the current time
     * @param displacementProfile whether the displacement increases or decreases down the tear
     * @param largestBaseShiftFractionsByBand largest absolute fraction of maximum displacement
     *                                       assigned to each band before temporal fluctuation; updated here
     * @param bandShifts existing displacements; updated where this tear wins
     */
    private static void assignTearToBands(int startBand, int tearLength, double signedShiftOfMaximum,
                                          double shiftPixels, DisplacementProfile displacementProfile,
                                          double[] largestBaseShiftFractionsByBand, double[] bandShifts) {
        int visibleLength = Math.min(tearLength, bandShifts.length - startBand);

        for (int offset = 0; offset < visibleLength; offset++) {
            // Reverse the original sequence of displacement strengths for increasing tears.
            // Keep the full intended length so clipping at the bottom does not change the shape.
            int distanceFromStrongestBand;
            if (displacementProfile == DisplacementProfile.DECREASING) {
                distanceFromStrongestBand = offset;
            } else {
                distanceFromStrongestBand = tearLength - 1 - offset;
            }

            // Divide the distance by the intended tear length to reduce displacement
            // by the same amount at every step away from the strongest band.
            double bandDisplacementMultiplier = 1.0 - (double) distanceFromStrongestBand / tearLength;
            double absoluteBaseShiftFraction = Math.abs(signedShiftOfMaximum) * bandDisplacementMultiplier;
            int affectedBand = startBand + offset;

            // Compare absolute displacement fractions before temporal fluctuation.
            // Otherwise overlapping tears could switch priority as their shifts change.
            // The first tear wins ties because only strictly larger fractions replace it.
            if (absoluteBaseShiftFraction > largestBaseShiftFractionsByBand[affectedBand]) {
                largestBaseShiftFractionsByBand[affectedBand] = absoluteBaseShiftFraction;
                bandShifts[affectedBand] = shiftPixels * bandDisplacementMultiplier;
            }
        }
    }

    /**
     * Shifts the pixel rows of each affected band using the original image's colors.
     *
     * See the developer guide, "Ordinary effects — HorizontalTearEffect".
     * @param input original image, unchanged
     * @param output independent ARGB copy of input; receives the shifted rows
     * @param bandShifts displacement in pixels for each band
     */
    private static void applyBandShifts(BufferedImage input, BufferedImage output, double[] bandShifts) {
        int width = output.getWidth();
        int height = output.getHeight();
        int bandCount = bandShifts.length;
        int[] destination = ImageSupport.getWritableARGBPixels(output);
        int[] originalRow = new int[width];

        for (int band = 0; band < bandCount; band++) {
            double shift = bandShifts[band];
            if (shift == 0) {
                continue;
            }

            // Divide the image into bands using their proportional start and end positions.
            // Rounding each boundary down avoids gaps when the height is not divisible by the band count.
            // Use long multiplication to avoid overflowing an int before division.
            int firstRow = (int) ((long) band * height / bandCount);
            int endRowExclusive = (int) (((long) band + 1) * height / bandCount);

            for (int y = firstRow; y < endRowExclusive; y++) {
                input.getRGB(0, y, width, 1, originalRow, 0, width);
                shiftPixelRow(originalRow, destination, y * width, shift);
            }
        }
    }

    /**
     * Fills one output row by reading horizontally displaced positions from the original row.
     *
     * See the developer guide, "Ordinary effects — HorizontalTearEffect".
     * @param originalRow source ARGB pixels in left-to-right order
     * @param destination writable output pixel array
     * @param rowStart index of the first output pixel in destination
     * @param shift signed horizontal displacement in pixels
     */
    private static void shiftPixelRow(int[] originalRow, int[] destination, int rowStart, double shift) {
        for (int x = 0; x < originalRow.length; x++) {
            // Read backwards from each destination position to ensure every output pixel is filled.
            double sourceX = x - shift;
            long leftX = (long) Math.floor(sourceX);
            double rightWeight = sourceX - leftX;

            // If a requested source position lies outside the row, use the original
            // pixel at the destination instead of wrapping to the opposite edge.
            int leftPixel = PixelCoordinates.getRowPixelOrFallback(originalRow, leftX, x);
            if (rightWeight == 0) {
                destination[rowStart + x] = leftPixel;
            } else {
                int rightPixel = PixelCoordinates.getRowPixelOrFallback(originalRow, leftX + 1, x);
                // Blend both color and opacity according to the fractional source position.
                // Invisible colors do not tint visible pixels (see PixelInterpolation).
                destination[rowStart + x] = PixelInterpolation.blendTwoPixels(leftPixel, rightPixel, rightWeight);
            }
        }
    }

    /** Controls how sideways displacement changes from top to bottom within each tear. */
    public enum DisplacementProfile {
        /** Largest displacement at the top, decreasing toward the original position. */
        DECREASING,
        /** Smallest displacement at the top, increasing toward the bottom. */
        INCREASING
    }

    /**
     * Horizontal tear settings. Width and height fractions refer to the full image.
     *
     * @param nominalBandCount positive nominal band count, capped at the image height during rendering
     * @param tearStartProbability probability of starting a tear at each band [0, 1]
     * @param maxShiftFraction maximum horizontal displacement as a fraction of image width [0, 1]
     * @param maxTearHeightFraction nominal maximum tear height as a fraction of image height [0, 1];
     *                              positive values allow at least one whole band, and rounding
     *                              band lengths or row boundaries can exceed the requested height
     * @param displacementProfile how displacement changes down each tear
     */
    public record Parameters(
            @ParameterInfo(description = "Number of candidate horizontal tear bands.",
                    unit = "bands",
                    minimum = ParameterValidation.MINIMUM_POSITIVE_COUNT, maximum = Integer.MAX_VALUE,
                    thresholds = HorizontalTearThresholds.class,
                    artisticRange = "nominalBandCount")
            int nominalBandCount,
            @ParameterInfo(description = "Chance of starting a tear at a candidate band.",
                    unit = "probability",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = HorizontalTearThresholds.class,
                    artisticRange = "tearStartProbability")
            double tearStartProbability,
            @ParameterInfo(description = "Maximum horizontal displacement.",
                    unit = "fraction of image width",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = HorizontalTearThresholds.class,
                    artisticRange = "maxShiftFraction")
            double maxShiftFraction,
            @ParameterInfo(description = "Maximum vertical extent of a tear.",
                    unit = "fraction of image height",
                    minimum = ParameterValidation.MINIMUM_NORMALIZED_VALUE, maximum = ParameterValidation.MAXIMUM_NORMALIZED_VALUE,
                    thresholds = HorizontalTearThresholds.class,
                    artisticRange = "maxTearHeightFraction")
            double maxTearHeightFraction,
            @ParameterInfo(description = "How displacement changes across a tear.")
            DisplacementProfile displacementProfile) {
        /**
         * Validates the technical limits of the supplied settings, independently of artistic thresholds.
         *
         * See the developer guide, "Ordinary effects — HorizontalTearEffect".
         * @throws IllegalArgumentException if the band count is not positive or any fraction is invalid
         * @throws NullPointerException if the displacement profile is null
         */
        public Parameters {
            Objects.requireNonNull(displacementProfile, "displacementProfile");
            ParameterValidation.validateNormalizedValue(tearStartProbability, "tearStartProbability");
            ParameterValidation.validateNormalizedValue(maxShiftFraction, "maxShiftFraction");
            ParameterValidation.validateNormalizedValue(maxTearHeightFraction, "maxTearHeightFraction");
            if (nominalBandCount < ParameterValidation.MINIMUM_POSITIVE_COUNT) {
                throw new IllegalArgumentException("Band count must be positive");
            }
        }

    }
}
