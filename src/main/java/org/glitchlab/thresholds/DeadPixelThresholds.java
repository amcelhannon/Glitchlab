package org.glitchlab.thresholds;

import java.util.OptionalDouble;
import java.util.OptionalInt;
import org.glitchlab.effects.DeadPixelEffect.ColorMode;

/**
 * Artistic ranges and color preference for persistent display damage.
 * Damaged row and column counts are an approved exception to normalized spatial
 * parameters: they are absolute counts, independent of image resolution.
 * Manual settings may exceed these artistic ranges; the effect caps line counts
 * at the available rows or columns.
 */
public record DeadPixelThresholds() {
    private static final double MINIMUM_PIXEL_DAMAGE_PROBABILITY = .001;
    private static final double PREFERRED_PIXEL_DAMAGE_PROBABILITY = .006;
    private static final double MAXIMUM_PIXEL_DAMAGE_PROBABILITY = .0375;
    private static final int MINIMUM_DAMAGED_LINES = 0;
    private static final int PREFERRED_DAMAGED_LINES = 2;
    private static final int MAXIMUM_DAMAGED_LINES = 6;
    private static final ColorMode PREFERRED_COLOR_MODE = ColorMode.MIXED;

    /**
     * Returns the damage probability range for nontransparent pixels not already
     * covered by a damaged row or column. This is a per-pixel probability, not
     * a guaranteed fraction of the entire image that will be damaged.
     * See the developer guide, "Ordinary effects — DeadPixelThresholds".
     * @return artistic individual pixel damage probability range [0, 1]
     */
    public DoubleRange pixelDamageProbability() {
        return new DoubleRange(MINIMUM_PIXEL_DAMAGE_PROBABILITY,
                OptionalDouble.of(PREFERRED_PIXEL_DAMAGE_PROBABILITY), MAXIMUM_PIXEL_DAMAGE_PROBABILITY);
    }

    /**
     * Returns the absolute row-count range, not a fraction of image height.
     * The effect selects distinct rows, capped at image height.
     * @return artistic count range for damaged full-width rows
     */
    public IntRange damagedRows() {
        return new IntRange(MINIMUM_DAMAGED_LINES, OptionalInt.of(PREFERRED_DAMAGED_LINES), MAXIMUM_DAMAGED_LINES);
    }

    /**
     * Returns the absolute column-count range, not a fraction of image width.
     * The effect selects distinct columns, capped at image width; damaged rows
     * take precedence where the lines intersect.
     * @return artistic count range for damaged full-height columns
     */
    public IntRange damagedColumns() {
        return new IntRange(MINIMUM_DAMAGED_LINES, OptionalInt.of(PREFERRED_DAMAGED_LINES), MAXIMUM_DAMAGED_LINES);
    }

    /**
     * Returns the preferred mode allowing black and the three RGB primary colors.
     * All three color modes remain available for manual and automatic selection.
     * @return preferred replacement color mode
     */
    public ColorMode preferredColorMode() {
        return PREFERRED_COLOR_MODE;
    }
}
