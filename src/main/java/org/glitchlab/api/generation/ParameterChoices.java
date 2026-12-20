package org.glitchlab.api.generation;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable choices for one effect's parameter resolution. Unspecified fields
 * use the selected default mode. Keys carry the value type, so manual choices
 * cannot accidentally assign a different type through the ordinary Java API.
 */
public final class ParameterChoices {
    /** How a parameter value is selected. */
    public enum Mode {
        /** Use the recorded preference or the established fallback. */
        PREFERRED,
        /** Sample using the selected artistic random policy. */
        RANDOM,
        /** Use the caller's supplied value without artistic clamping. */
        MANUAL
    }

    /** A catalog-owned typed parameter identifier. Its name is for display, not parsing.
     * @param <T> value type accepted by this key
     */
    public static final class Key<T> {
        /** Display name; key identity is not derived from this string. */
        private final String name;
        /** Runtime boxed value class used to check manual selections. */
        private final Class<T> type;

        /**
         * Creates a key with stable identity; distinct keys remain distinct even if named alike.
         * See the developer guide, "Generation and temporal mathematics — ParameterChoices".
         * @param name display name, never a string-based lookup identifier
         * @param type Java value type, boxed for primitive settings
         */
        Key(String name, Class<T> type) {
            this.name = Objects.requireNonNull(name);
            this.type = Objects.requireNonNull(type);
        }

        /** Exposes the display label.
         * @return the parameter name for display
         */
        public String name() { return name; }

        /** Exposes the runtime class for value checking.
         * @return the Java value type, using boxed types for primitive values
         */
        public Class<T> type() { return type; }
    }

    /** One explicit selection.
     * @param mode selection mode
     * @param value manual value, or null for automatic choices
     */
    private record Choice(Mode mode, Object value) { }

    /** Selection mode used when the key has no override. */
    private final Mode defaultMode;
    /** Immutable map of explicit per-key selections. */
    private final Map<Key<?>, Choice> overrides;

    /**
     * Stores a default selection mode and an immutable snapshot of explicit choices.
     * @param defaultMode fallback selection mode
     * @param overrides explicit selections
     * See the developer guide, "Generation and temporal mathematics — ParameterChoices".
     */
    private ParameterChoices(Mode defaultMode, Map<Key<?>, Choice> overrides) {
        this.defaultMode = defaultMode;
        this.overrides = Map.copyOf(overrides);
    }

    /** Creates an exact-preference selection.
     * @return choices using preferred values or established fallbacks unless overridden
     */
    public static ParameterChoices preferred() {
        return new ParameterChoices(Mode.PREFERRED, Map.of());
    }

    /** Creates a random-by-default selection.
     * @return choices using random values unless overridden
     */
    public static ParameterChoices random() {
        return new ParameterChoices(Mode.RANDOM, Map.of());
    }

    /**
     * Overrides one field with its recorded preference.
     * @param key catalog key to override
     * @return a new selection with the specified key using its preferred value
     */
    public ParameterChoices withPreferred(Key<?> key) {
        return withOverride(key, new Choice(Mode.PREFERRED, null));
    }

    /**
     * Overrides one field with random selection.
     * @param key catalog key to override
     * @return a new selection with the specified key using random sampling
     */
    public ParameterChoices withRandom(Key<?> key) {
        return withOverride(key, new Choice(Mode.RANDOM, null));
    }

    /**
     * Stores a manual value without restricting it to artistic ranges.
     * The effect's parameter constructor checks technical validity at resolution.
     * @param <T> Java value type of the key
     * @param key catalog key for the desired parameter
     * @param value non-null value in the parameter's documented units
     * @return a new selection with this override
     */
    public <T> ParameterChoices withManual(Key<T> key, T value) {
        return withOverride(key, new Choice(Mode.MANUAL, key.type().cast(Objects.requireNonNull(value))));
    }

    /**
     * Returns an independent immutable selection with one override added or replaced.
     * See the developer guide, "Generation and temporal mathematics — ParameterChoices".
     * @param key catalog key to override
     * @param choice mode and, only for manual selections, the supplied value
     * @return the updated selection without modifying this object
     */
    private ParameterChoices withOverride(Key<?> key, Choice choice) {
        var updated = new HashMap<>(overrides);
        updated.put(Objects.requireNonNull(key), choice);
        return new ParameterChoices(defaultMode, updated);
    }

    /**
     * See the developer guide, "Generation and temporal mathematics — ParameterChoices".
     * @param key catalog key to resolve
     * @return the effective selection mode for the supplied key
     */
    Mode selectionModeFor(Key<?> key) {
        Choice choice = overrides.get(key);
        return choice == null ? defaultMode : choice.mode();
    }

    /** Reads a previously selected manual value using its key type.
     * @param <T> key value type
     * @param key catalog key already known to use manual mode
     * @return caller-supplied value
     */
    <T> T manualValue(Key<T> key) {
        return key.type().cast(overrides.get(key).value());
    }

    /** Lists overrides for the unused-key check.
     * @return the immutable set of explicitly configured keys
     */
    Set<Key<?>> explicitKeys() { return overrides.keySet(); }
}
