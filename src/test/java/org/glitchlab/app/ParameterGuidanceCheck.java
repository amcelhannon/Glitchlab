package org.glitchlab.app;

import java.util.Scanner;
import java.util.Arrays;
import java.util.List;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.util.regex.Pattern;
import org.glitchlab.api.generation.EffectParameterPolicy;
import org.glitchlab.api.generation.ParameterInfo;
import org.glitchlab.thresholds.DoubleRange;
import org.glitchlab.thresholds.IntRange;
import org.glitchlab.api.generation.EffectParameterPolicies;
import org.glitchlab.api.generation.SamplingPolicy;
import org.glitchlab.api.morph.VoronoiMorphEffect;
import org.glitchlab.api.morph.VoronoiMorphParameters;
import org.glitchlab.effects.*;

/** Checks visible guidance, context-dependent ranges and unchanged constructor validation. */
public final class ParameterGuidanceCheck {
    /** Number of successful assertions. */
    private static int assertions;

    /** Prevents instantiation of this test class. */
    private ParameterGuidanceCheck() { }

    /** Runs catalog-wide guidance and native input checks as part of FoundationCheck.
     * @throws Exception if a library-owned annotation or constructor cannot be accessed
     */
    public static void run() throws Exception {
        assertions = 0;
        for (var policy : EffectParameterPolicies.getAllParameterPolicies()) {
            if (!policy.getDefinition().requiresPreparation()) verifyOrdinaryPolicy(policy);
        }
        var rgb = EffectParameterPolicies.RGB_SPLIT.sampleParameters(0, SamplingPolicy.EXACT_PREFERRED);
        String rgbPrompts = capture(RGBSplitEffect.Parameters.class, rgb, "0.8,180\n", new RGBSplitEffect.Parameters(.8, 180));
        assertContains(rgbPrompts, "Technical: [0, 1]", "Artistic: [0.01, 0.05]; preferred 0.02", "Units: degrees", "Artistic: [0, 360]; preferred 0", "[0.02,0.0]");
        var scan = EffectParameterPolicies.SCANLINES.sampleParameters(0, SamplingPolicy.EXACT_PREFERRED);
        var scanChanged = new ScanLineEffect.Parameters(140, scan.thicknessFraction(), scan.darkness(), scan.randomizeDarkness(), scan.transitionLines());
        String scanPrompts = capture(ScanLineEffect.Parameters.class, scan, ":fields\n140\n\n\n\n\n", scanChanged);
        assertContains(scanPrompts, "Artistic: [80, 170]; preferred 120", "nominalScanlineCount=120): [0.3, 0.75]; preferred 0.45", "nominalScanlineCount=140): [0.45, 0.75]; preferred 0.6", "Technical: [1, 2147483647]");
        var depth = EffectParameterPolicies.BIT_DEPTH_REDUCTION.sampleParameters(0, SamplingPolicy.EXACT_PREFERRED);
        String bitPrompts = capture(BitDepthReductionEffect.Parameters.class, depth, "1,LUMA,true\n", new BitDepthReductionEffect.Parameters(1, BitDepthReductionEffect.Mode.LUMA, true));
        assertContains(bitPrompts, "Technical: [1, 8]", "mode=RGB): [2, 4]; preferred 3", "mode=LUMA): [1, 4]; preferred 3", "[RGB, LUMA]");
        var sort = EffectParameterPolicies.PIXEL_SORT.sampleParameters(0, SamplingPolicy.EXACT_PREFERRED);
        String sortPrompts = capture(PixelSortEffect.Parameters.class, sort, "\n", sort);
        assertContains(sortPrompts, "Artistic: [0, 0.25]; preferred 0.15", "Artistic: [0.75, 1]; preferred 0.85", "Must not exceed maximumLuma", "Must not be below minimumLuma", "symmetric window", "Artistic: [1, 1]; preferred 1");
        var chroma = EffectParameterPolicies.CHROMA_SUBSAMPLING.sampleParameters(0, SamplingPolicy.EXACT_PREFERRED);
        String chromaPrompts = capture(ChromaSubsamplingEffect.Parameters.class, chroma, "\n", chroma);
        assertContains(chromaPrompts, "Artistic: [0.04, 0.16]; preferred 0.1", "Range applies to active axis only; zero disables it", "Artistic: [0.5, 1]; preferred 0.85");
        var morph = new VoronoiMorphEffect.Parameters(new VoronoiMorphEffect.MorphConfiguration(VoronoiMorphParameters.defaults(), "target,alternate", 0, 0, VoronoiMorphEffect.ContentMode.FIXED_IMAGE), 0);
        String morphPrompts = capture(VoronoiMorphEffect.Parameters.class, morph, "\n".repeat(6), morph);
        assertContains(morphPrompts, "Technical: (0, 2]", "Technical: [0, 2]", "image-dependent allocation limits", "Logical target source identifier", "[target,alternate]", "target media's own clock", "recipe output clock", "[FIXED_IMAGE, LIVE_MAPPING]");
        if (morphPrompts.contains("Artistic:")) throw new AssertionError("Invented morph ranges");
        assertions++;
        verifyRecord(morph);
        verifyRecord(scanChanged);
        // Both sides of the Scanline thickness breakpoint are exercised through the real reader.
        verifyRecord(new ScanLineEffect.Parameters(129, scan.thicknessFraction(), scan.darkness(),
                scan.randomizeDarkness(), scan.transitionLines()));
        verifyRecord(new ScanLineEffect.Parameters(130, scan.thicknessFraction(), scan.darkness(),
                scan.randomizeDarkness(), scan.transitionLines()));
        verifyBooleanParsingAndRetry();
        verifySharedEnumAndRecordRetry();
        verifyBuilderInputRecovery();
        System.out.println("ParameterGuidanceCheck passed: " + assertions + " assertions; all 16 effect families, nested records, annotation links, constructor bounds and displayed recommendations");

    }

    /** Allows the focused suite to run independently of the full foundation suite.
     * @param args unused command-line arguments
     * @throws Exception if a guidance contract fails
     */
    public static void main(String[] args) throws Exception { run(); }

    /** Validates the metadata and round-trips native values for a concrete ordinary policy.
     * @param policy authoritative built-in policy
     * @param <P> concrete record type
     * @throws Exception if a record's guidance or constructor is inconsistent
     */
    private static <P> void verifyOrdinaryPolicy(EffectParameterPolicy<P> policy) throws Exception {
        var type = policy.getDefinition().getParameterType();
        var preferred = policy.sampleParameters(0, SamplingPolicy.EXACT_PREFERRED);
        verifyRecord(preferred);
        for (var sampling : SamplingPolicy.values()) {
            for (long seed : new long[]{Long.MIN_VALUE, -1, 0, 1, Long.MAX_VALUE}) {
                P parameters = policy.sampleParameters(seed, sampling);
                capture(type, preferred, ReviewCheck.formatScalarRecord(parameters) + "\n", parameters);
                capture(type, parameters, "\n", parameters);
                String fields = ":fields\n" + "\n".repeat(type.getRecordComponents().length);
                capture(type, parameters, fields, parameters);
            }
        }
    }

    /** Examines every declared component, its real constructor and the actual visible guidance.
     * Nested records are visited independently so their own sibling dependencies stay in scope.
     * @param record a valid current parameter configuration
     * @throws Exception if reflective access, a link or an input boundary fails
     */
    private static void verifyRecord(Object record) throws Exception {
        var components = record.getClass().getRecordComponents();
        var values = new Object[components.length];
        for (int index = 0; index < components.length; index++) {
            values[index] = components[index].getAccessor().invoke(record);
        }
        String output = ConsoleTestOutput.capture(() -> ConsoleInput.printRecordGuidance(record));
        for (int index = 0; index < components.length; index++) {
            var component = components[index];
            var info = component.getAnnotation(ParameterInfo.class);
            check(info != null, "Missing annotation: " + record.getClass() + "." + component.getName());
            check(!info.description().isBlank(), "Missing description: " + component.getName());
            String heading = component.getName() + ": " + info.description();
            int start = output.indexOf(heading);
            check(start >= 0, "Missing heading " + heading);
            int end = output.indexOf('\n', start);
            while (end >= 0 && output.startsWith("  ", end + 1)) end = output.indexOf('\n', end + 1);
            String section = output.substring(start, end < 0 ? output.length() : end);
            if (component.getType().isRecord()) {
                verifyRecord(values[index]);
            } else {
                assertContains(section, values[index] instanceof Enum<?> choice ? choice.name() : values[index].toString());
                if (component.getType() == int.class || component.getType() == double.class) {
                    check(!info.unit().isBlank(), "Missing numeric units: " + component.getName());
                    verifyTechnicalRange(record, components, values, index, info, section);
                } else if (component.getType().isEnum()) {
                    for (Object choice : component.getType().getEnumConstants()) {
                        assertContains(section, ((Enum<?>) choice).name());
                        assertConstructorResult(record, components, values, index, choice, true);
                    }
                } else if (component.getType() == boolean.class) {
                    assertConstructorResult(record, components, values, index, false, true);
                    assertConstructorResult(record, components, values, index, true, true);
                }
            }
            verifyArtisticLink(components, values, info, section);
        }
    }

    /** Checks displayed endpoints and adjacent constructor boundaries independently of the CLI.
     * @param record current configuration
     * @param components record component declarations
     * @param values current native values
     * @param index numerical parameter being checked
     * @param info parameter guidance annotation
     * @param section visible guidance for this component
     * @throws Exception if a constructor cannot be accessed
     */
    private static void verifyTechnicalRange(Object record, RecordComponent[] components, Object[] values,
                                              int index, ParameterInfo info, String section) throws Exception {
        boolean integer = components[index].getType() == int.class;
        double minimum = integer ? Math.max(info.minimum(), Integer.MIN_VALUE) : info.minimum();
        double maximum = integer ? Math.min(info.maximum(), Integer.MAX_VALUE) : info.maximum();
        var display = Pattern.compile("Technical: ([\\[(])([^,]+), ([^\\])]+)([\\])])").matcher(section);
        check(display.find(), "Missing technical interval: " + section);
        check(Double.parseDouble(display.group(2).replace("-infinity", "-Infinity")) == minimum,
                "Incorrect displayed technical minimum: " + section);
        check(Double.parseDouble(display.group(3).replace("+infinity", "Infinity")) == maximum,
                "Incorrect displayed technical maximum: " + section);
        check(display.group(1).equals(Double.isFinite(minimum) && info.minimumInclusive() ? "[" : "("),
                "Incorrect lower endpoint inclusion: " + section);
        check(display.group(4).equals(Double.isFinite(maximum) && info.maximumInclusive() ? "]" : ")"),
                "Incorrect upper endpoint inclusion: " + section);
        if (integer) {
            int lower = (int) minimum, upper = (int) maximum;
            assertConstructorResult(record, components, values, index, lower, info.minimumInclusive());
            assertConstructorResult(record, components, values, index, upper, info.maximumInclusive());
            if (lower > Integer.MIN_VALUE) assertConstructorResult(record, components, values, index, lower - 1, false);
            if (upper < Integer.MAX_VALUE) assertConstructorResult(record, components, values, index, upper + 1, false);
        } else {
            if (Double.isFinite(minimum)) {
                assertConstructorResult(record, components, values, index, minimum, info.minimumInclusive());
                assertConstructorResult(record, components, values, index, Math.nextDown(minimum), false);
                assertConstructorResult(record, components, values, index, Math.nextUp(minimum), true);
            } else assertConstructorResult(record, components, values, index, -Double.MAX_VALUE, true);
            if (Double.isFinite(maximum)) {
                assertConstructorResult(record, components, values, index, maximum, info.maximumInclusive());
                assertConstructorResult(record, components, values, index, Math.nextUp(maximum), false);
                assertConstructorResult(record, components, values, index, Math.nextDown(maximum), true);
            } else assertConstructorResult(record, components, values, index, Double.MAX_VALUE, true);
            for (double invalid : new double[]{Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY}) {
                assertConstructorResult(record, components, values, index, invalid, false);
            }
        }
    }

    /** Invokes the record's canonical constructor to test a proposed parameter value.
     * Luma endpoints are tested with their coupled endpoint equal so the interval test
     * does not accidentally fail merely because the other endpoint remains at its default.
     * @param record original parameter record
     * @param components canonical component order
     * @param values valid current configuration
     * @param index component being replaced
     * @param candidate proposed native value
     * @param accepted whether technical validation should accept the value
     * @throws Exception for unexpected reflection failures
     */
    private static void assertConstructorResult(Object record, RecordComponent[] components, Object[] values,
                                                 int index, Object candidate, boolean accepted) throws Exception {
        var arguments = values.clone();
        arguments[index] = candidate;
        if (record instanceof PixelSortEffect.Parameters &&
                (components[index].getName().equals("minimumLuma") || components[index].getName().equals("maximumLuma"))) {
            for (int other = 0; other < components.length; other++) {
                if (components[other].getName().equals("minimumLuma") || components[other].getName().equals("maximumLuma")) {
                    arguments[other] = candidate;
                }
            }
        }
        boolean actual;
        try {
            record.getClass().getConstructor(Arrays.stream(components).map(RecordComponent::getType)
                    .toArray(Class<?>[]::new)).newInstance(arguments);
            actual = true;
        } catch (InvocationTargetException exception) {
            if (!(exception.getCause() instanceof IllegalArgumentException)) throw exception;
            actual = false;
        }
        check(actual == accepted, "Incorrect annotation bound for " + record.getClass() + "."
                + components[index].getName() + " = " + candidate + "; accepted=" + actual);
    }

    /** Resolves every explicit annotation link and compares its displayed range to the existing threshold.
     * @param components containing record's components
     * @param values current native values
     * @param info guidance annotation
     * @param section actual visible text for the annotated parameter
     * @throws Exception for invalid threshold or dependency references
     */
    private static void verifyArtisticLink(RecordComponent[] components, Object[] values,
                                           ParameterInfo info, String section) throws Exception {
        if (info.artisticRange().isEmpty()) {
            check(info.thresholds() == Void.class && info.dependsOn().isEmpty(), "Unused threshold/dependency link");
            return;
        }
        check(info.thresholds() != Void.class, "Missing threshold owner");
        Object thresholds = info.thresholds().getConstructor().newInstance();
        if (info.dependsOn().isEmpty()) {
            verifyDisplayedArtisticRange(info.thresholds().getMethod(info.artisticRange()).invoke(thresholds),
                    "Artistic: ", section);
        } else {
            int dependencyIndex = -1;
            for (int index = 0; index < components.length; index++) {
                if (components[index].getName().equals(info.dependsOn())) dependencyIndex = index;
            }
            check(dependencyIndex >= 0, "Unknown dependency: " + info.dependsOn());
            Class<?> type = components[dependencyIndex].getType();
            Object[] contexts = type.isEnum() ? type.getEnumConstants() : new Object[]{values[dependencyIndex]};
            var accessor = info.thresholds().getMethod(info.artisticRange(), type);
            for (Object context : contexts) {
                verifyDisplayedArtisticRange(accessor.invoke(thresholds, context),
                        "Artistic (" + info.dependsOn() + "=" + context + "): ", section);
            }
        }
    }

    /** Checks all displayed numeric endpoints and any preferred value against a threshold range.
     * @param range authoritative existing threshold value
     * @param prefix expected context label
     * @param section visible parameter guidance
     */
    private static void verifyDisplayedArtisticRange(Object range, String prefix, String section) {
        int start = section.indexOf(prefix);
        check(start >= 0, "Missing artistic context " + prefix);
        String line = section.substring(start + prefix.length()).split("\n", 2)[0];
        var display = Pattern.compile("\\[([^,]+), ([^\\]]+)\\](?:; preferred (.+))?").matcher(line);
        check(display.matches(), "Invalid recommendation display: " + line);
        if (range instanceof IntRange integers) {
            verifyDisplayedNumber(display.group(1), integers.minimum());
            verifyDisplayedNumber(display.group(2), integers.maximum());
            if (integers.preferred().isPresent()) verifyDisplayedNumber(display.group(3), integers.preferred().getAsInt());
            else check(display.group(3) == null, "Invented preferred integer");
        } else if (range instanceof DoubleRange decimals) {
            verifyDisplayedNumber(display.group(1), decimals.minimum());
            verifyDisplayedNumber(display.group(2), decimals.maximum());
            if (decimals.preferred().isPresent()) verifyDisplayedNumber(display.group(3), decimals.preferred().getAsDouble());
            else check(display.group(3) == null, "Invented preferred decimal");
        } else throw new AssertionError("Invalid artistic range type: " + range);
    }

    /** Checks display-only approximation and requires explicit marking of rounded values.
     * @param displayed native endpoint or visibly approximate decimal
     * @param expected exact threshold endpoint
     */
    private static void verifyDisplayedNumber(String displayed, double expected) {
        check(displayed != null, "Missing recommendation");
        boolean approximate = displayed.startsWith("~");
        double actual = Double.parseDouble(approximate ? displayed.substring(1) : displayed);
        check(Math.abs(actual - expected) <= Math.abs(expected) * 0.000005,
                "Displayed threshold changed materially: " + displayed + " vs " + expected);
        check((actual != expected) == approximate, "Approximation marker does not match displayed value: " + displayed);
    }

    /** Confirms both Boolean input styles share one parser and guided prompting retries invalid input. */
    private static void verifyBooleanParsingAndRetry() {
        for (String choice : List.of("yes", "y", "true", "TRUE")) check(ConsoleInput.parseBoolean(choice), "True spelling " + choice);
        for (String choice : List.of("no", "n", "false", "FALSE")) check(!ConsoleInput.parseBoolean(choice), "False spelling " + choice);
        String output = ConsoleTestOutput.capture(() -> {
            try (var scanner = new Scanner("perhaps\nyes\n")) {
                check(new ConsoleInput(scanner).readBoolean("Choice", false), "Guided Boolean retry");
            }
        });
        assertContains(output, "Invalid answer.");
        var noise = EffectParameterPolicies.NOISE.sampleParameters(0, SamplingPolicy.EXACT_PREFERRED);
        capture(NoiseEffect.Parameters.class, noise, "120,0.3,0.1,yes,0.65\n",
                new NoiseEffect.Parameters(120, .3, .1, true, .65));
        try {
            capture(NoiseEffect.Parameters.class, noise, "120,0.3,0.1,perhaps,0.65\n", noise);
            throw new AssertionError("Invalid record Boolean accepted");
        } catch (IllegalArgumentException expected) { assertions++; }
    }

    /** Verifies common enum parsing and that a rejected nested record cannot modify retry defaults. */
    private static void verifySharedEnumAndRecordRetry() {
        var depth = EffectParameterPolicies.BIT_DEPTH_REDUCTION.sampleParameters(0, SamplingPolicy.EXACT_PREFERRED);
        capture(BitDepthReductionEffect.Parameters.class, depth, "3,lUmA,false\n",
                new BitDepthReductionEffect.Parameters(3, BitDepthReductionEffect.Mode.LUMA, false));
        for (var policy : SamplingPolicy.values()) {
            try (var scanner = new Scanner(policy.name().toLowerCase(java.util.Locale.ROOT) + "\n")) {
                ConsoleTestOutput.capture(() -> check(new ConsoleInput(scanner).readEnum("Policy", SamplingPolicy.PREFERRED) == policy,
                        "Standalone enum prompt uses declared identifiers"));
            }
        }
        try (var scanner = new Scanner("not-a-mode\n")) {
            try {
                ConsoleTestOutput.capture(() -> new ConsoleInput(scanner).readEnum("Mode", BitDepthReductionEffect.Mode.RGB));
                throw new AssertionError("Invalid standalone enum accepted");
            } catch (IllegalArgumentException expected) {
                check(expected.getMessage().contains("[RGB, LUMA]"), "Invalid choice lists declared alternatives");
            }
        }
        var configuration = new VoronoiMorphEffect.MorphConfiguration(VoronoiMorphParameters.defaults(),
                "original-target", 0, 0, VoronoiMorphEffect.ContentMode.FIXED_IMAGE);
        // Fail at the parent enum after accepting a nested record and changing the target.
        String retryOutput = ConsoleTestOutput.capture(() -> {
            try (var scanner = new Scanner("\nchanged-target\n\n\nnot-a-mode\n" + "\n".repeat(5))) {
                var result = new ConsoleInput(scanner).readParameterRecordWithRetry(
                        VoronoiMorphEffect.MorphConfiguration.class, configuration);
                check(result.equals(configuration), "Rejected parent record must not change retry defaults");
            }
        });
        assertContains(retryOutput, "Invalid parameters:", "original-target");
    }

    /** Verifies guided retries, advanced rollback and read-only guidance inspection. */
    private static void verifyBuilderInputRecovery() {
        var initialRecipe = new org.glitchlab.api.recipe.Recipe("source", new org.glitchlab.api.stack.EffectStack());
        String guided = ConsoleTestOutput.capture(() -> {
            try (var scanner = new Scanner("4\n3\n17\nbad\n.02,90\n")) {
                var recipe = new GuidedRecipeBuilder(scanner).buildStillRecipe(false);
                var entry = recipe.stack().entries().getFirst();
                check(entry.seed() == 17, "Retry retained renderer seed");
                check(entry.trajectory().keyframes().getFirst().value().equals(
                        new RGBSplitEffect.Parameters(.02, 90)), "Retry accepted corrected parameters");
            }
        });
        assertContains(guided, "Invalid parameters:");
        String advanced = ConsoleTestOutput.capture(() -> {
            try (var scanner = new Scanner("2\nRGBSplit\n1\n0\n2,0\n8\n0\n")) {
                var result = new AdvancedRecipeBuilder(scanner, initialRecipe).edit(CLITestWorkspace.recipeFiles(scanner));
                check(result.equals(initialRecipe), "Invalid edit and inspection leave recipe intact");
            }
        });
        for (var policy : EffectParameterPolicies.getAllParameterPolicies()) {
            assertContains(advanced, policy.getName());
        }
        assertContains(advanced, "Scanline recommended minimum random region height");
    }

    /** Counts and validates a single focused assertion.
     * @param condition required invariant
     * @param message description of a potential failure
     */
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        assertions++;
    }

    /** Captures actual console prompts and verifies that the resulting record is correct.
     * @param type trusted parameter record class
     * @param defaults current record
     * @param script simulated answers
     * @param expected expected record after entry
     * @param <P> parameter type
     * @return displayed console text
     */
    private static <P> String capture(Class<P> type, P defaults, String script, P expected) {
        return ConsoleTestOutput.capture(() -> {
            try (var scanner = new Scanner(script)) {
                P actual = new ConsoleInput(scanner).readParameterRecord(type, defaults);
                if (!expected.equals(actual)) throw new AssertionError("Unexpected record: " + actual);
                assertions++;
            }
        });
    }

    /** Checks each expected statement in captured prompt output.
     * @param output captured console output
     * @param fragments required text fragments
     */
    private static void assertContains(String output, String... fragments) {
        for (String fragment : fragments) {
            if (!output.contains(fragment)) throw new AssertionError("Missing: " + fragment + "\n" + output);
            assertions++;
        }
    }
}
