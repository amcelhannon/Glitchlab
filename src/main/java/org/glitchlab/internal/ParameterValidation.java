package org.glitchlab.internal;

/**
 * Shared validation for effect settings expressed as normalized fractions or probabilities.
 * These checks enforce technical validity, not preferred artistic ranges.
 * This utility is for internal use, not part of the public API.
 */
public final class ParameterValidation {
    /** Minimum positive count used by technical count validation. */
    public static final int MINIMUM_POSITIVE_COUNT = 1;
    /** Minimum nonnegative count used by technical count validation. */
    public static final int MINIMUM_NONNEGATIVE_COUNT = 0;

    /** Inclusive lower endpoint of normalized fractions and probabilities. */
    public static final double MINIMUM_NORMALIZED_VALUE = 0.0;
    /** Inclusive upper endpoint of normalized fractions and probabilities. */
    public static final double MAXIMUM_NORMALIZED_VALUE = 1.0;

    /**
     * Prevents creation of instances of this utility class.
     * See the developer guide, "Shared resources and effect contracts — ParameterValidation".
     */
    private ParameterValidation() {}

    /**
     * Validates a fraction or probability between 0 and 1, inclusive.
     * Rejects invalid values rather than silently changing the requested setting.
     *
     * See the developer guide, "Shared resources and effect contracts — ParameterValidation".
     * @param value fraction or probability to validate
     * @param name parameter name used in error messages
     * @throws IllegalArgumentException if value is not finite or lies outside [0, 1]
     */
    public static void validateNormalizedValue(double value, String name) {
        if (!isNormalizedValue(value)) {
            throw new IllegalArgumentException(name + " must be in [0, 1]");
        }
    }

    /**
     * Tests the same finite inclusive interval as validateNormalizedValue, without throwing.
     * Useful for composite validations that retain their own contextual exception messages.
     * See the developer guide, "Shared resources and effect contracts — ParameterValidation".
     * @param value candidate fraction or probability
     * @return true for finite values in [0, 1]
     */
    public static boolean isNormalizedValue(double value) {
        return Double.isFinite(value) && value >= MINIMUM_NORMALIZED_VALUE && value <= MAXIMUM_NORMALIZED_VALUE;
    }
}
