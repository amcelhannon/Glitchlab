package org.glitchlab.api.generation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Human-readable guidance for a parameter record component. This metadata does not
 * validate values or affect generation, serialization or rendering. Numerical limits
 * must reference the same constants used by the record's validation. Artistic ranges
 * refer to existing threshold accessors, never to duplicated numerical literals.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.RECORD_COMPONENT)
public @interface ParameterInfo {
    /**
     * Supplies concise explanation of the parameter's effect.
     * @return concise explanation of the parameter's effect
     */
    String description();
    /**
     * Supplies native units, or an empty string for nonnumeric settings.
     * @return native units, or an empty string for nonnumeric settings
     */
    String unit() default "";
    /**
     * Supplies technical lower endpoint, or negative infinity if none is declared.
     * @return technical lower endpoint, or negative infinity if none is declared
     */
    double minimum() default Double.NEGATIVE_INFINITY;
    /**
     * Supplies technical upper endpoint, or positive infinity if none is declared.
     * @return technical upper endpoint, or positive infinity if none is declared
     */
    double maximum() default Double.POSITIVE_INFINITY;
    /**
     * Supplies whether the finite lower endpoint is included.
     * @return whether the finite lower endpoint is included
     */
    boolean minimumInclusive() default true;
    /**
     * Supplies whether the finite upper endpoint is included.
     * @return whether the finite upper endpoint is included
     */
    boolean maximumInclusive() default true;
    /**
     * Supplies additional technical constraints not represented by an interval.
     * @return additional technical constraints not represented by an interval
     */
    String technicalNote() default "";
    /**
     * Supplies existing public threshold record, or Void when no range is established.
     * @return existing public threshold record, or Void when no range is established
     */
    Class<?> thresholds() default Void.class;
    /**
     * Supplies explicit existing accessor returning IntRange or DoubleRange.
     * @return explicit existing accessor returning IntRange or DoubleRange
     */
    String artisticRange() default "";
    /**
     * Supplies optional name of one record component required by the range accessor.
     * @return optional name of one record component required by the range accessor
     */
    String dependsOn() default "";
    /**
     * Supplies contextual explanation of an artistic range, if necessary.
     * @return contextual explanation of an artistic range, if necessary
     */
    String artisticNote() default "";
}
