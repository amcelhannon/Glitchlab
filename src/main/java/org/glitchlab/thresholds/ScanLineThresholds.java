package org.glitchlab.thresholds;

import java.util.OptionalDouble;
import java.util.OptionalInt;

// Java ColorModel.getRGBdefault(): 8-bit RGB channel range; see ARGB.
import static org.glitchlab.internal.ARGB.MAX_CHANNEL_VALUE;

/**
 * Artistic preferences for default and randomly generated scanlines.
 * These values do not restrict mathematically valid manual settings.
 * Region selection belongs to EffectRegion, but its random height limit is specific to scanlines.
 */
public record ScanLineThresholds() {
 
    // Original approved minimum, preferred and maximum values, in that order.
    private static final IntRange NOMINAL_SCANLINE_COUNT = new IntRange(80, OptionalInt.of(120), 170);
 
    // Convert the original darkness values from [0, 255] to fractions [0, 1].
    private static final DoubleRange DARKNESS = new DoubleRange(30 / (double) MAX_CHANNEL_VALUE,
            OptionalDouble.of(50 / (double) MAX_CHANNEL_VALUE), 150 / (double) MAX_CHANNEL_VALUE);
 
    // Randomly selected scanline regions must cover at least 10% of the image height.
    private static final double MINIMUM_REGION_HEIGHT = 0.1;
 
    // The approved thickness ranges depend on the requested line count, not the actual
    // number drawn after limiting the count to the image height in pixels.
    private static final int THICKNESS_CHANGE_LINE_COUNT = 130;
    private static final DoubleRange THICKNESS_FEWER_LINES = new DoubleRange(0.30, OptionalDouble.of(0.45), 0.75);
    private static final DoubleRange THICKNESS_MORE_LINES = new DoubleRange(0.45, OptionalDouble.of(0.60), 0.75);
 
    private static final BooleanPreference RANDOMIZE_DARKNESS = BooleanPreference.EQUAL;
    private static final BooleanPreference TRANSITION_LINES = BooleanPreference.EQUAL;
    private static final boolean DEFAULT_RANDOMIZE_DARKNESS = true;
    private static final boolean DEFAULT_TRANSITION_LINES = true;

    /**
     * Returns the requested number of scanlines across the full image height.
     * Rendering caps the actual count at the number of pixel rows.
     *
     * @return minimum, preferred and maximum requested line counts
     */
    public IntRange nominalScanlineCount() {
        return NOMINAL_SCANLINE_COUNT;
    }

    /**
     * Returns the base darkness range [0, 1], where zero leaves RGB unchanged
     * and one turns a fully covered pixel black without changing its opacity.
     * Random darkness variation may increase or decrease the selected base value.
     *
     * See the developer guide, "Ordinary effects — ScanLineThresholds".
     * @return minimum, preferred and maximum base darkness fractions
     */
    public DoubleRange darkness() {
        return DARKNESS;
    }
 
    /**
     * Returns the minimum allowed height for a randomly generated scanline region.
     * The parameter generator must use this when choosing an EffectRegion for scanlines.
     * It does not limit manually selected regions or regions generated for other effects.
     *
     * @return minimum region height as a fraction of the full image height [0, 1]
     */
    public double minimumRegionHeight() {
        return MINIMUM_REGION_HEIGHT;
    }
 
    /**
     * Describes the artistic preference for varying darkness over time.
     * Enabling and disabling have equal probability in random selection.
     *
     * @return equal random probability for randomized darkness
     */
    public BooleanPreference randomizeDarkness() {
        return RANDOMIZE_DARKNESS;
    }
 
    /**
     * Describes the artistic preference for faint transitions at scanline edges.
     * Enabling and disabling have equal probability in random selection.
     *
     * @return equal random probability for transition lines
     */
    public BooleanPreference transitionLines() {
        return TRANSITION_LINES;
    }
 
    /**
     * Supplies the exact preferred-mode setting independently of random-selection probability.
     * @return true; darkness variation is enabled by default
     */
    public boolean defaultRandomizeDarkness() {
        return DEFAULT_RANDOMIZE_DARKNESS;
    }

    /**
     * Supplies the exact preferred-mode setting independently of random-selection probability.
     * @return true; transition lines are enabled by default
     */
    public boolean defaultTransitionLines() {
        return DEFAULT_TRANSITION_LINES;
    }

    /**
     * Returns the artistic thickness range for the requested line count.
     * Thickness is the fraction of the distance between consecutive line starts
     * occupied by a dark line; the rest is the gap. Higher line counts have a
     * greater minimum and preferred fraction, not necessarily thicker lines in pixels.
     * The two ranges overlap so a thickness can remain valid when the count crosses the cutoff.
     *
     * See the developer guide, "Ordinary effects — ScanLineThresholds".
     * @param lines requested full-height line count, before rendering caps it at the image height
     * @return minimum, preferred and maximum thickness fractions [0, 1]
     */
    public DoubleRange thickness(int lines) {
        if (lines < THICKNESS_CHANGE_LINE_COUNT) {
            return THICKNESS_FEWER_LINES;
        }
        return THICKNESS_MORE_LINES;
    }
}
