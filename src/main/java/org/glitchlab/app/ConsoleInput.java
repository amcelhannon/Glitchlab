package org.glitchlab.app;

import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.thresholds.DoubleRange;
import org.glitchlab.thresholds.IntRange;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.Locale;
import java.util.Scanner;
import java.util.function.Function;

/** Shared console prompt and scalar parsing rules; callers decide how to handle invalid edits. */
final class ConsoleInput {
    /** Significant digits used only for displaying artistic recommendations. */
    private static final int RECOMMENDATION_SIGNIFICANT_DIGITS = 6;

    /** Caller-owned input shared by the application and its guided builder. */
    private final Scanner input;

    /** Creates a retrying prompt interface without taking ownership of the scanner.
     * @param input console scanner
     */
    ConsoleInput(Scanner input) { this.input = input; }

    /**
     * Reads a trimmed answer, using the displayed default for a blank line.
     * @param input console scanner
     * @param prompt setting label
     * @param fallback default answer
     * @return answer or default
     */
    static String ask(Scanner input, String prompt, String fallback) {
        System.out.print(prompt + " [" + fallback + "]: ");
        String value = input.nextLine().trim();
        return value.isEmpty() ? fallback : value;
    }

    /**
     * Parses a bounded integer without deciding whether to retry the prompt.
     * @param answer text entered at the console
     * @param minimum inclusive lower bound
     * @param maximum inclusive upper bound
     * @return validated integer
     */
    static int parseInteger(String answer, int minimum, int maximum) {
        int value = Integer.parseInt(answer);
        if (value < minimum || value > maximum) throw new IllegalArgumentException("Outside range");
        return value;
    }

    /**
     * Parses a finite bounded number; NaN and infinity are never console defaults.
     * @param answer text entered at the console
     * @param minimum inclusive lower bound
     * @param maximum inclusive upper bound
     * @return validated scalar
     */
    static double parseDecimal(String answer, double minimum, double maximum) {
        double value = Double.parseDouble(answer);
        if (!Double.isFinite(value) || value < minimum || value > maximum) {
            throw new IllegalArgumentException("Expected a finite number within range");
        }
        return value;
    }

    /**
     * Parses an explicit Boolean answer; invalid input is not silently treated as false.
     * @param answer text entered at the console
     * @return accepted Boolean choice
     */
    static boolean parseBoolean(String answer) {
        return switch (answer.toLowerCase(Locale.ROOT)) {
            case "y", "yes", "true" -> true;
            case "n", "no", "false" -> false;
            default -> throw new IllegalArgumentException("Enter yes/no or true/false");
        };
    }
    /**
     * Reads a trimmed answer through the shared input boundary.
     * @param prompt display label
     * @param fallback default answer
     * @return entered or default value
     */
    String ask(String prompt, String fallback) { return ConsoleInput.ask(input, prompt, fallback); }
    /**
     * Displays numbered choices and retries invalid selection indices.
     * @param prompt setting label
     * @param fallback one-based default index
     * @param options visible choices in order
     * @return one-based selected index
     */
    int readMenuChoice(String prompt, int fallback, String... options) {
        for (int index = 0; index < options.length; index++) {
            System.out.println("  " + (index + 1) + ". " + options[index]);
        }
        return readInteger(prompt, fallback, 1, options.length);
    }
    /**
     * Reads an integer within the inclusive bounds, retrying invalid answers.
     * @param prompt setting label
     * @param fallback default integer
     * @param min inclusive minimum
     * @param max inclusive maximum
     * @return validated integer
     */
    int readInteger(String prompt, int fallback, int min, int max) {
        return readValidatedAnswer(prompt + (max == Integer.MAX_VALUE ? " (at least " + min + ")" : " (" + min + "-" + max + ")"), Integer.toString(fallback), answer -> ConsoleInput.parseInteger(answer, min, max));
    }
    /**
     * Reads a signed 64-bit number, retaining the exact accepted value.
     * @param prompt setting label
     * @param fallback default number, often a newly suggested seed
     * @return validated number
     */
    long readLong(String prompt, long fallback) { return readValidatedAnswer(prompt, Long.toString(fallback), Long::parseLong); }
    /**
     * Reads a finite bounded number, retrying invalid answers.
     * @param prompt setting label
     * @param fallback default number
     * @param min inclusive minimum
     * @param max inclusive maximum
     * @return validated scalar
     */
    double readDecimal(String prompt, double fallback, double min, double max) {
        return readValidatedAnswer(prompt, Double.toString(fallback), answer -> ConsoleInput.parseDecimal(answer, min, max));
    }
    /**
     * Reads a Boolean choice, retrying unrecognized text.
     * @param prompt question label
     * @param fallback default answer
     * @return selected Boolean
     */
    boolean readBoolean(String prompt, boolean fallback) {
        return readValidatedAnswer(prompt + " (y/n)", fallback ? "y" : "n", ConsoleInput::parseBoolean);
    }
    /**
     * Repeats a prompt until the supplied scalar parser accepts its answer. Unlike
     * the advanced editor, guided prompting retries individual invalid fields.
     * @param prompt setting label
     * @param fallback default answer
     * @param parser validation and conversion function
     * @param <T> parsed type
     * @return validated answer
     */
    private <T> T readValidatedAnswer(String prompt, String fallback, Function<String, T> parser) {
        while (true) {
            try { return parser.apply(ask(prompt, fallback)); }
            catch (IllegalArgumentException invalid) {
                System.out.println("Invalid answer. " + invalid.getMessage());
            }
        }
    }

    /**
     * Reads a single enum choice using its declared identifiers, without retrying.
     * Advanced edits use this operation so an invalid choice rejects the whole edit.
     * @param prompt setting label
     * @param fallback default constant and source of the trusted enum type
     * @param <E> enum type
     * @return selected constant
     * @throws IllegalArgumentException if the answer does not name a constant
     */
    <E extends Enum<E>> E readEnum(String prompt, E fallback) {
        Class<E> enumType = fallback.getDeclaringClass();
        String selection = ask(prompt + " " + Arrays.stream(enumType.getEnumConstants())
                .map(Enum::name).toList(), fallback.name());
        return enumType.cast(parseEnum(enumType, selection));
    }

    /** Recursively displays a trusted parameter record without collecting input.
     * @param record configuration whose current values supply dependent range context
     */
    static void printRecordGuidance(Object record) {
        var components = record.getClass().getRecordComponents();
        var values = readComponentValues(record, components);
        for (int index = 0; index < components.length; index++) {
            var component = components[index];
            printParameterGuidance(component, components, values);
            if (component.getType().isRecord()) {
                printRecordGuidance(values[index]);
            } else {
                System.out.println("  " + formatParameterPrompt(component) + ": " + formatParameterValue(values[index]));
            }
        }
    }

    /** Reads the components in declaration order without exposing private fields.
     * @param record trusted, nonnull record instance supplied by the library
     * @param components its public record components, in declaration order
     * @return exact native values, including nested immutable records
     */
    private static Object[] readComponentValues(Object record, RecordComponent[] components) {
        var values = new Object[components.length];
        try {
            for (int index = 0; index < components.length; index++) {
                values[index] = components[index].getAccessor().invoke(record);
            }
            return values;
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Cannot read parameter record " + record.getClass().getName(), exception);
        }
    }

    /**
     * Collects manual native values from a catalog parameter record (or a nested
     * preparation record). Blank answers retain current values. Record constructors,
     * rather than CLI rules, enforce technical and cross-field constraints.
     * @param parameterType trusted, concrete library record type
     * @param defaults current or library-supplied default record
     * @param <P> parameter type
     * @return newly constructed, validated parameters
     * @throws IllegalArgumentException if entered values are invalid
     */
    <P> P readParameterRecord(Class<P> parameterType, P defaults) {
        return parameterType.cast(readRecord(parameterType.cast(defaults), null));
    }

    /**
     * Repeats a guided parameter prompt until the entire record is valid. Every
     * attempt starts from the original defaults, including nested values; failed
     * construction never commits part of the configuration. Advanced editing uses
     * readParameterRecord directly so its enclosing edit can be rejected instead.
     * @param parameterType trusted concrete library record type
     * @param defaults current or library-supplied default record
     * @param <P> parameter type
     * @return validated parameters
     */
    <P> P readParameterRecordWithRetry(Class<P> parameterType, P defaults) {
        while (true) {
            try {
                return readParameterRecord(parameterType, defaults);
            } catch (IllegalArgumentException invalid) {
                System.out.println("Invalid parameters: " + invalid.getMessage());
            }
        }
    }

    /**
     * Selects a full, seeded random, or manual normalized region. Random draws are
     * resolved immediately using the library's effect-specific recommendations.
     * @param definition effect whose random region rules apply
     * @param defaults region retained by an empty answer
     * @return resolved region, not instructions to sample again
     */
    org.glitchlab.api.EffectRegion readEffectRegion(
            org.glitchlab.api.generation.EffectDefinition<?> definition,
            org.glitchlab.api.EffectRegion defaults) {
        String current = defaults.left() + "," + defaults.top() + "," + defaults.right() + "," + defaults.bottom();
        String answer = ask("Region (left,top,right,bottom; :full; :random; :fields)", current);
        if (answer.equalsIgnoreCase(":full")) return org.glitchlab.api.EffectRegion.FULL_IMAGE;
        if (answer.equalsIgnoreCase(":random")) {
            long seed = readLong("Region seed", java.util.concurrent.ThreadLocalRandom.current().nextLong());
            double minimumWidth = readDecimal("Minimum width fraction", 0, 0, 1);
            if (definition == org.glitchlab.api.generation.EffectCatalog.SCANLINES) {
                System.out.println("Scanlines enforce the recommended minimum random region height: "
                        + new org.glitchlab.thresholds.ScanLineThresholds().minimumRegionHeight());
            }
            double minimumHeight = readDecimal("Minimum height fraction", 0, 0, 1);
            return org.glitchlab.api.generation.RegionSampling.sampleRegion(definition, seed,
                    minimumWidth, minimumHeight);
        }
        return (org.glitchlab.api.EffectRegion) readRecord(defaults, answer);
    }

    /**
     * Prompts for record components in declaration order and invokes the canonical
     * constructor. Nested records are prompted as groups; flat scalar records
     * retain the existing compact comma-separated input and :fields option.
     * Java exposes the declared component types in the canonical constructor's
     * argument order, so the exact signature can be obtained without guessing
     * types from field names or accessing private fields. Each nested record is
     * constructed and validated before it becomes an argument of its parent.
     * Reflection errors indicate a developer contract failure, not invalid input.
     * @param defaults non-null trusted record instance
     * @param suppliedAnswer optional already collected compact answer; null prompts normally
     * @return a validated record of the same concrete type
     */
    private Object readRecord(Object defaults, String suppliedAnswer) {
        Class<?> recordType = defaults.getClass();
        RecordComponent[] components = recordType.getRecordComponents();
        if (components == null) throw new IllegalStateException("Expected a parameter record: " + recordType);
        var componentTypes = Arrays.stream(components).map(RecordComponent::getType).toArray(Class<?>[]::new);
        var previousValues = readComponentValues(defaults, components);

        // A free-text logical identifier may contain commas. Only compact native
        // scalar records without text or nested components use positional input.
        boolean compact = Arrays.stream(componentTypes).allMatch(type ->
                type.isPrimitive() || type.isEnum());
        String[] answers = null;
        if (compact) {
            if (Arrays.stream(components).anyMatch(component -> {
                ParameterInfo info = component.getAnnotation(ParameterInfo.class);
                return info != null && !info.dependsOn().isEmpty();
            })) {
                System.out.println("Dependent ranges use the displayed current values; :fields updates the context as you enter values.");
            }
            for (RecordComponent component : components) {
                printParameterGuidance(component, components, previousValues);
            }
            String labels = String.join(", ", Arrays.stream(components)
                    .map(ConsoleInput::formatParameterPrompt).toList());
            String current = String.join(",", Arrays.stream(previousValues)
                    .map(ConsoleInput::formatParameterValue).toList());
            String answer = suppliedAnswer == null
                    ? ask(labels + " (native values; :fields for individual prompts)", current) : suppliedAnswer;
            if (!answer.equals(":fields")) {
                answers = answer.split(",", -1);
                if (answers.length != components.length) {
                    throw new IllegalArgumentException("Expected " + components.length + " values");
                }
            }
        }

        // Keep the defaults intact for this attempt. Earlier accepted sibling values
        // supply context for later dependent recommendations in individual prompts.
        var values = previousValues.clone();
        for (int index = 0; index < components.length; index++) {
            Class<?> type = componentTypes[index];
            Object previousValue = previousValues[index];
            if (answers == null) {
                printParameterGuidance(components[index], components, values);
            }
            if (type.isRecord()) {
                System.out.println(components[index].getName() + ":");
                values[index] = readRecord(previousValue, null);
            } else {
                String answer = answers == null
                        ? ask(formatParameterPrompt(components[index]), formatParameterValue(previousValue))
                        : answers[index].trim();
                values[index] = answer.isEmpty() ? previousValue : parseParameterValue(type, answer);
            }
        }
        try {
            return recordType.getConstructor(componentTypes).newInstance(values);
        } catch (InvocationTargetException exception) {
            // Constructor validation errors are user input errors, not reflection failures.
            if (exception.getCause() instanceof IllegalArgumentException invalid) throw invalid;
            throw new IllegalStateException("Parameter constructor failed", exception.getCause());
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Cannot construct parameter record " + recordType.getName(), exception);
        }
    }

    /**
     * Presents library-supplied information without imposing additional input constraints.
     * For dependent ranges, the values are those collected so far; compact entry uses
     * the current record as context. Enum-dependent ranges show every available mode.
     * @param component parameter being presented
     * @param components components of its containing record
     * @param values current or newly collected native values
     */
    private static void printParameterGuidance(RecordComponent component,
                                               RecordComponent[] components, Object[] values) {
        ParameterInfo info = component.getAnnotation(ParameterInfo.class);
        if (info == null) return;
        System.out.println(component.getName() + ": " + info.description()
                + (info.unit().isEmpty() ? "" : " Units: " + info.unit() + "."));
        if (component.getType() == double.class || component.getType() == int.class) {
            // For an unbounded int, Java's native range is still a real limit.
            boolean integer = component.getType() == int.class;
            double minimum = integer ? Math.max(info.minimum(), Integer.MIN_VALUE) : info.minimum();
            double maximum = integer ? Math.min(info.maximum(), Integer.MAX_VALUE) : info.maximum();
            String lower = Double.isFinite(minimum) ? formatBound(minimum) : "-infinity";
            String upper = Double.isFinite(maximum) ? formatBound(maximum) : "+infinity";
            String left = info.minimumInclusive() && Double.isFinite(minimum) ? "[" : "(";
            String right = info.maximumInclusive() && Double.isFinite(maximum) ? "]" : ")";
            System.out.println("  Technical: " + left + lower + ", " + upper + right
                    + (component.getType() == double.class ? " (finite values)" : ""));
        }
        if (!info.technicalNote().isEmpty()) System.out.println("  " + info.technicalNote());
        if (!info.artisticRange().isEmpty()) {
            printArtisticRanges(info, components, values);
        }
        if (!info.artisticNote().isEmpty()) System.out.println("  " + info.artisticNote());
    }

    /**
     * Reads an explicitly linked public threshold accessor. Only zero arguments or
     * one named sibling parameter are supported; there is no expression evaluation,
     * effect dispatch, field-name inference, or user-selected reflection target.
     * The declared sibling type selects the exact accessor signature (including
     * primitives). During individual input, earlier siblings have their newly
     * entered values; later siblings still have their defaults. Enum dependencies
     * show all choices, so the display cannot imply a later choice is fixed.
     * The resulting range is advice, never an extra validation rule.
     * @param info component annotation supplied by the library
     * @param components containing record components
     * @param values current values in component order
     * @throws IllegalStateException if a developer-supplied link is invalid
     */
    private static void printArtisticRanges(ParameterInfo info, RecordComponent[] components,
                                             Object[] values) {
        try {
            Object thresholds = info.thresholds().getConstructor().newInstance();
            if (info.dependsOn().isEmpty()) {
                Object range = info.thresholds().getMethod(info.artisticRange()).invoke(thresholds);
                System.out.println("  Artistic: " + formatArtisticRange(range));
                return;
            }
            for (int index = 0; index < components.length; index++) {
                RecordComponent dependency = components[index];
                if (!dependency.getName().equals(info.dependsOn())) continue;
                var accessor = info.thresholds().getMethod(info.artisticRange(), dependency.getType());
                // An enum can be edited later in the record's declaration order.
                // Show every choice instead of implying the old mode is binding.
                Object[] contexts = dependency.getType().isEnum()
                        ? dependency.getType().getEnumConstants() : new Object[] {values[index]};
                for (Object context : contexts) {
                    System.out.println("  Artistic (" + dependency.getName() + "="
                            + formatParameterValue(context) + "): "
                            + formatArtisticRange(accessor.invoke(thresholds, context)));
                }
                return;
            }
            throw new IllegalStateException("Unknown range dependency: " + info.dependsOn());
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Invalid artistic range link: " + info.artisticRange(), exception);
        }
    }

    /**
     * Formats existing artistic ranges without treating them as technical limits.
     * @param range existing integer or floating-point threshold range
     * @return inclusive endpoints and preferred value, if established
     */
    private static String formatArtisticRange(Object range) {
        if (range instanceof IntRange integers) {
            return "[" + integers.minimum() + ", " + integers.maximum() + "]"
                    + (integers.preferred().isPresent() ? "; preferred " + integers.preferred().getAsInt() : "");
        }
        if (range instanceof DoubleRange decimals) {
            return "[" + formatRecommendation(decimals.minimum()) + ", " + formatRecommendation(decimals.maximum()) + "]"
                    + (decimals.preferred().isPresent() ? "; preferred " + formatRecommendation(decimals.preferred().getAsDouble()) : "");
        }
        throw new IllegalStateException("Expected an existing artistic range");
    }

    /** Formats artistic guidance to six significant digits without rounding any accepted input.
     * @param value authoritative threshold value
     * @return concise recommendation, marked approximate if rounded
     */
    private static String formatRecommendation(double value) {
        var exact = java.math.BigDecimal.valueOf(value);
        var rounded = exact.round(new java.math.MathContext(RECOMMENDATION_SIGNIFICANT_DIGITS)).stripTrailingZeros();
        return (exact.compareTo(rounded) == 0 ? "" : "~") + rounded.toPlainString();
    }

    /**
     * Formats a numerical endpoint without rounding its native value.
     * @param value finite endpoint
     * @return decimal representation, omitting a redundant integral decimal point
     */
    private static String formatBound(double value) {
        return java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    /**
     * Displays the actual component name and, where applicable, its enum choices.
     * Names are labels only: no units or ranges are inferred from their spelling.
     * @param component declared parameter component
     * @return prompt label and available enum values
     */
    private static String formatParameterPrompt(RecordComponent component) {
        Class<?> type = component.getType();
        if (type.isEnum()) {
            return component.getName() + " " + Arrays.stream(type.getEnumConstants()).map(ConsoleInput::formatParameterValue).toList();
        }
        if (type == boolean.class) return component.getName() + " (true/false)";
        return component.getName();
    }

    /**
     * Formats the native value, using the actual enum identifier even if an enum
     * supplies a custom display string. The result can be entered again unchanged.
     * @param value current scalar value
     * @return accepted console representation
     */
    private static String formatParameterValue(Object value) {
        return value instanceof Enum<?> constant ? constant.name() : value.toString();
    }

    /**
     * Converts native console text to the declared scalar Java type. This is
     * parsing only; valid artistic and technical domains remain library concerns.
     * @param type declared component type
     * @param answer nonblank input text
     * @return parsed scalar or enum constant
     */
    private static Object parseParameterValue(Class<?> type, String answer) {
        if (type == int.class) return Integer.parseInt(answer);
        if (type == long.class) return Long.parseLong(answer);
        if (type == double.class) return parseDecimal(answer, -Double.MAX_VALUE, Double.MAX_VALUE);
        if (type == String.class) return answer;
        if (type == boolean.class) return parseBoolean(answer);
        if (type.isEnum()) return parseEnum(type, answer);
        throw new IllegalStateException("Unsupported parameter component type: " + type.getName());
    }

    /**
     * Resolves an enum by its declared identifier, ignoring case. Both record
     * components and standalone enum prompts use this parser; retry policy belongs
     * to the caller. Custom enum display strings are not accepted identifiers.
     * @param enumType trusted declared enum class
     * @param answer nonblank console text
     * @return matching enum constant
     * @throws IllegalArgumentException if no declared identifier matches
     */
    static Enum<?> parseEnum(Class<?> enumType, String answer) {
        if (!enumType.isEnum()) {
            throw new IllegalStateException("Expected an enum type: " + enumType.getName());
        }
        for (Object constant : enumType.getEnumConstants()) {
            Enum<?> enumConstant = (Enum<?>) constant;
            if (enumConstant.name().equalsIgnoreCase(answer)) return enumConstant;
        }
        throw new IllegalArgumentException("Expected one of "
                + Arrays.stream(enumType.getEnumConstants()).map(ConsoleInput::formatParameterValue).toList());
    }
}
