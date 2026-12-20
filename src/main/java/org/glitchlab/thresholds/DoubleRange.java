package org.glitchlab.thresholds;

import java.util.Objects;
import java.util.OptionalDouble;

/**
 * Inclusive artistic bounds for a floating-point parameter, with an optional preferred value.
 * All present values must be finite. The parameter determines the units and technical limits;
 * this record does not assume a normalized range or choose a sampling distribution.
 * Valid manual settings may lie outside these artistic bounds.
 *
 * @param minimum lowest value in the artistic range
 * @param preferred preferred value, or an empty optional if none is established
 * @param maximum highest value in the artistic range
 */
public record DoubleRange(double minimum, OptionalDouble preferred, double maximum) {

    /**
     * Creates a finite, ordered range; equal endpoints and a preference at either endpoint are valid.
     *
     * See the developer guide, "Ordinary effects — DoubleRange".
     * @param minimum inclusive lower bound, in the parameter's units
     * @param preferred optional preferred value, in the same units
     * @param maximum inclusive upper bound, in the same units
     * @throws NullPointerException if the optional itself is null
     * @throws IllegalArgumentException if a present value is non-finite, the bounds are reversed,
     *                                  or the preference is outside them
     */
    public DoubleRange {
        Objects.requireNonNull(preferred, "preferred");
        if (!Double.isFinite(minimum) || !Double.isFinite(maximum) || minimum > maximum) {
            throw new IllegalArgumentException("Invalid artistic bounds");
        }
        if (preferred.isPresent()) {
            double preferredValue = preferred.getAsDouble();
            if (!Double.isFinite(preferredValue) || preferredValue < minimum || preferredValue > maximum) {
                throw new IllegalArgumentException("Invalid artistic bounds");
            }
        }
    }

    /**
     * Tests membership in this inclusive artistic interval, not technical validity.
     * See the developer guide, "Ordinary effects — DoubleRange".
     * @param value candidate in the range's units
     * @return true when between the endpoints, inclusive; NaN and infinities are excluded
     */
    public boolean contains(double value) {
        return value >= minimum && value <= maximum;
    }
}
