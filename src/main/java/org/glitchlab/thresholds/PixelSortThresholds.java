package org.glitchlab.thresholds;

import java.util.OptionalDouble;
import java.util.OptionalInt;
import org.glitchlab.effects.PixelSortEffect;

import org.glitchlab.effects.PixelSortEffect.Axis;
import org.glitchlab.effects.PixelSortEffect.Metric;
import org.glitchlab.effects.PixelSortEffect.Order;
import org.glitchlab.internal.ParameterValidation;

/** Existing human-approved pixel sorting settings, separate from technical parameter limits. */
public record PixelSortThresholds() {
    private static final double MINIMUM_MAX_RUN_FRACTION = .10;
    private static final double PREFERRED_MAX_RUN_FRACTION = .40;
    private static final double MAXIMUM_MAX_RUN_FRACTION = 1;
    private static final double AUTOMATED_RUN_ACTIVATION_PROBABILITY = 1;
    private static final LumaWindow NARROW_WINDOW = new LumaWindow(.25, .75);
    private static final LumaWindow PREFERRED_WINDOW = new LumaWindow(.15, .85);
    private static final LumaWindow UNRESTRICTED_WINDOW = new LumaWindow(0, 1);
    private static final Axis PREFERRED_AXIS = Axis.HORIZONTAL;
    private static final Metric PREFERRED_METRIC = Metric.LUMA;
    private static final Order PREFERRED_ORDER = Order.ASCENDING;

    private static final int MAXIMUM_AUTOMATIC_BLOCK_SIZE_PIXELS = 2;

    /** Returns the approved automatic block sizes; larger positive sizes remain manually valid.
     * @return inclusive artistic range in pixels, with size one preferred
     */
    public IntRange blockSizePixels() {
        return new IntRange(PixelSortEffect.MINIMUM_BLOCK_SIZE_PIXELS,
                OptionalInt.of(PixelSortEffect.MINIMUM_BLOCK_SIZE_PIXELS), MAXIMUM_AUTOMATIC_BLOCK_SIZE_PIXELS);
    }

    /**
     * The renderer rounds the requested limit to whole blocks and splits longer eligible groups.
     * See the developer guide, "Ordinary effects — PixelSortThresholds".
     * @return artistic range for the maximum run length as a fraction of the active image dimension
     */
    public DoubleRange maxRunFraction() {
        return new DoubleRange(MINIMUM_MAX_RUN_FRACTION, OptionalDouble.of(PREFERRED_MAX_RUN_FRACTION),
                MAXIMUM_MAX_RUN_FRACTION);
    }

    /**
     * Automatic settings select every eligible run of at least two pixels; this does not guarantee
     * that every pixel is eligible or changes position. Manual probability may be lower.
     * See the developer guide, "Ordinary effects — PixelSortThresholds".
     * @return artistic run selection probability range
     */
    public DoubleRange runActivationProbability() {
        return new DoubleRange(AUTOMATED_RUN_ACTIVATION_PROBABILITY,
                OptionalDouble.of(AUTOMATED_RUN_ACTIVATION_PROBABILITY), AUTOMATED_RUN_ACTIVATION_PROBABILITY);
    }

    /**
     * Returns the artistic lower endpoint range derived from the reviewed luma windows.
     * @return inclusive lower endpoint range, not an independent complete window
     */
    public DoubleRange minimumLuma() {
        return new DoubleRange(unrestrictedWindow().lower(),
                OptionalDouble.of(preferredWindow().lower()), narrowWindow().lower());
    }

    /**
     * Returns the artistic upper endpoint range derived from the reviewed luma windows.
     * @return inclusive upper endpoint range, not an independent complete window
     */
    public DoubleRange maximumLuma() {
        return new DoubleRange(narrowWindow().upper(),
                OptionalDouble.of(preferredWindow().upper()), unrestrictedWindow().upper());
    }

    /** Returns the narrowest reviewed normalized luma window, for either sorting metric.
     * @return narrowest reviewed normalized luma window, for either sorting metric
     */
    public LumaWindow narrowWindow() {
        return NARROW_WINDOW;
    }

    /** Returns the preferred normalized luma window, for either sorting metric.
     * @return preferred normalized luma window, for either sorting metric
     */
    public LumaWindow preferredWindow() {
        return PREFERRED_WINDOW;
    }

    /** Returns the window allowing all luma values; fully transparent pixels remain ineligible.
     * @return window allowing all luma values; fully transparent pixels remain ineligible
     */
    public LumaWindow unrestrictedWindow() {
        return UNRESTRICTED_WINDOW;
    }

    /** Returns the preferred direction of pixel runs.
     * @return preferred direction of pixel runs
     */
    public Axis preferredAxis() {
        return PREFERRED_AXIS;
    }

    /** Returns the preferred pixel comparison method.
     * @return preferred pixel comparison method
     */
    public Metric preferredMetric() {
        return PREFERRED_METRIC;
    }

    /** Returns the preferred sorting order.
     * @return preferred sorting order
     */
    public Order preferredOrder() {
        return PREFERRED_ORDER;
    }

    /**
     * Coupled inclusive normalized luma limits for eligibility, independent of the sorting metric.
     * @param lower minimum luma [0, 1]
     * @param upper maximum luma [0, 1]
     */
    public record LumaWindow(double lower, double upper) {
        /**
         * Validates the inclusive luma interval.
         * See the developer guide, "Ordinary effects — PixelSortThresholds".
         * @param lower minimum normalized luma [0, 1]
         * @param upper maximum normalized luma [0, 1]
         * @throws IllegalArgumentException if either bound is invalid or the limits are reversed
         */
        public LumaWindow {
            if (!ParameterValidation.isNormalizedValue(lower)
                    || !ParameterValidation.isNormalizedValue(upper) || lower > upper) {
                throw new IllegalArgumentException("Invalid luma window");
            }
        }
    }
}
