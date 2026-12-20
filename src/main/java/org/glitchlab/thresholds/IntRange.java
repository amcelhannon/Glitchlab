package org.glitchlab.thresholds;

import java.util.Objects;
import java.util.OptionalInt;

/**
 * Inclusive artistic bounds for an integer parameter, with an optional preferred value.
 * The parameter determines the units and technical limits. This record describes
 * artistic settings; it neither selects a value nor restricts valid manual settings.
 *
 * @param minimum lowest value in the artistic range
 * @param preferred preferred value, or an empty optional if none is established
 * @param maximum highest value in the artistic range
 */
public record IntRange(int minimum, OptionalInt preferred, int maximum) {

    /**
     * Creates an ordered range; equal endpoints and a preference at either endpoint are valid.
     *
     * See the developer guide, "Ordinary effects — IntRange".
     * @param minimum inclusive lower bound, in the parameter's units
     * @param preferred optional preferred value, in the same units
     * @param maximum inclusive upper bound, in the same units
     * @throws NullPointerException if the optional itself is null
     * @throws IllegalArgumentException if the bounds are reversed or the preference is outside them
     */
    public IntRange {
        Objects.requireNonNull(preferred, "preferred");
        if (minimum > maximum) {
            throw new IllegalArgumentException("Invalid artistic bounds");
        }
        if (preferred.isPresent()) {
            int preferredValue = preferred.getAsInt();
            if (preferredValue < minimum || preferredValue > maximum) {
                throw new IllegalArgumentException("Invalid artistic bounds");
            }
        }
    }

    /**
     * Tests membership in this inclusive artistic interval, not technical validity.
     * See the developer guide, "Ordinary effects — IntRange".
     * @param value candidate in the range's units
     * @return true when between the endpoints, inclusive
     */
    public boolean contains(int value) {
        return value >= minimum && value <= maximum;
    }
}
