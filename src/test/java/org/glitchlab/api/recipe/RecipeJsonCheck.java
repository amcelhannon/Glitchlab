package org.glitchlab.api.recipe;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.generation.ActivationCurve;
import org.glitchlab.api.generation.EffectParameterPolicies;
import org.glitchlab.api.generation.EffectParameterPolicy;
import org.glitchlab.api.generation.InterpolationMode;
import org.glitchlab.api.generation.Keyframe;
import org.glitchlab.api.morph.VoronoiMorphEffect;
import org.glitchlab.api.morph.VoronoiMorphParameters;
import org.glitchlab.api.stack.EffectStack;
import org.glitchlab.api.stack.EffectStackEntry;
import org.glitchlab.effects.NoiseEffect;
import org.glitchlab.effects.VHSRollEffect;

/** Exercises resolved recipe serialization, strict rejection and reproducible rendering. */
public final class RecipeJsonCheck {
    /** Independent document editor for constructing deliberately invalid test inputs. */
    private static final ObjectMapper DOCUMENT_EDITOR = new ObjectMapper();

    /** Prevents construction of this stateless executable check. */
    private RecipeJsonCheck() { }

    /**
     * Checks the current format for all registered effects and malformed documents.
     * @throws Exception if test JSON or rendering cannot be completed
     */
    public static void run() throws Exception {
        verifyAllEffectsRoundTrip();
        verifyIndividualEffectRoundTrips();
        verifyRenderingRoundTrip();
        verifyMalformedDocumentsRejected();
        verifyInvalidMorphConfigurationRejected();
        System.out.println("Recipe JSON checks passed");
    }

    /** Verifies each built-in policy, including manual-only morphs, and extreme seeds. */
    private static void verifyAllEffectsRoundTrip() {
        Recipe recipe = createMixedRecipe();
        String json = RecipeJsonCodec.encodeRecipe(recipe);
        Recipe decoded = RecipeJsonCodec.decodeRecipe(json);
        assertCondition(recipe.equals(decoded), "Mixed recipe must round-trip exactly");
        assertCondition(decoded.stack().entries().size() == 17,
                "Fifteen ordinary effects and two morph occurrences must survive the round-trip");
        assertCondition(RecipeJsonCodec.encodeRecipe(decoded).equals(json),
                "Re-encoding the resolved recipe must preserve its document");
        var empty = new Recipe("source", new EffectStack());
        assertCondition(empty.equals(RecipeJsonCodec.decodeRecipe(RecipeJsonCodec.encodeRecipe(empty))),
                "An empty still-image recipe must round-trip");
    }

    /**
     * Isolates each effect occurrence, including both morph modes, so a failure
     * identifies its specific parameter type. Both signed seed extremes and all
     * three transition modes are tested independently of the mixed-recipe check.
     */
    private static void verifyIndividualEffectRoundTrips() {
        int roundTrips = 0;
        for (var entry : createMixedRecipe().stack().entries()) {
            for (long seed : new long[]{Long.MIN_VALUE, Long.MAX_VALUE}) {
                verifyOccurrenceRoundTrip(entry, seed);
                roundTrips++;
            }
        }
        assertCondition(roundTrips == 34, "All ordinary effects and both morph modes must be tested");
        System.out.println("Individual effect JSON round trips: " + roundTrips);
    }

    /**
     * Tests the exact configuration of one occurrence, including its timing,
     * activation, region and nested typed parameter records.
     * @param <P> parameter type carried by the occurrence
     * @param entry original configured occurrence
     * @param seed signed seed to preserve without numeric rounding
     */
    private static <P> void verifyOccurrenceRoundTrip(EffectStackEntry<P> entry, long seed) {
        var policy = entry.trajectory().parameterPolicy();
        P first = entry.trajectory().keyframes().getFirst().value();
        P last = entry.trajectory().keyframes().getLast().value();
        var trajectory = policy.createParameterTrajectory(List.of(
                new Keyframe<>(0, first, InterpolationMode.HOLD),
                new Keyframe<>(.5, first, InterpolationMode.LINEAR),
                new Keyframe<>(1, last, InterpolationMode.SMOOTH),
                new Keyframe<>(2, first, InterpolationMode.HOLD)));
        var occurrence = new EffectStackEntry<>(seed, .125, trajectory, entry.region(),
                .25, entry.activation());
        var original = new Recipe("source", new EffectStack(List.of(occurrence)), 4,
                List.of(new Recipe.SourcePause(.5, 1), new Recipe.SourcePause(2, 2.5)));
        String json = RecipeJsonCodec.encodeRecipe(original);
        Recipe decoded = RecipeJsonCodec.decodeRecipe(json);
        String description = policy.getName() + " with seed " + seed;
        assertCondition(original.equals(decoded), "Configuration differs for " + description);
        assertCondition(json.equals(RecipeJsonCodec.encodeRecipe(decoded)),
                "Encoded fields differ for " + description);
    }

    /**
     * Builds a recipe covering all definitions, HOLD/LINEAR/SMOOTH, signed seeds,
     * nonzero clocks, an activation curve, source pauses and two prepared occurrences.
     * @return deterministic resolved recipe with both fixed-image and live-mapping morphs
     */
    private static Recipe createMixedRecipe() {
        var entries = new ArrayList<EffectStackEntry<?>>();
        for (var policy : EffectParameterPolicies.getAllParameterPolicies()) {
            if (!policy.getDefinition().requiresPreparation()) {
                entries.add(createOrdinaryEntry(policy));
            }
        }
        var preparation = new VoronoiMorphParameters(48, VoronoiMorphParameters.Fit.CENTER_CROP,
                VoronoiMorphParameters.Strategy.HYBRID, .025, 2, 1, 1.5, .6);
        for (var contentMode : VoronoiMorphEffect.ContentMode.values()) {
            var configuration = new VoronoiMorphEffect.MorphConfiguration(preparation, "target",
                    0, .5, contentMode);
            var trajectory = EffectParameterPolicies.VORONOI_MORPH.createParameterTrajectory(List.of(
                    new Keyframe<>(0, new VoronoiMorphEffect.Parameters(configuration, 0), InterpolationMode.LINEAR),
                    new Keyframe<>(1, new VoronoiMorphEffect.Parameters(configuration, 1), InterpolationMode.HOLD),
                    new Keyframe<>(2, new VoronoiMorphEffect.Parameters(configuration, .4), InterpolationMode.SMOOTH)));
            entries.add(new EffectStackEntry<>(Long.MIN_VALUE, 0, trajectory, EffectRegion.FULL_IMAGE));
        }
        return new Recipe("source", new EffectStack(entries), 3,
                List.of(new Recipe.SourcePause(1, 2)));
    }

    /**
     * Creates one resolved occurrence using its authoritative typed policy.
     * @param <P> parameter type of the ordinary effect
     * @param policy built-in ordinary effect policy
     * @return ordinary configured occurrence with a deterministic seed and region
     */
    private static <P> EffectStackEntry<P> createOrdinaryEntry(EffectParameterPolicy<P> policy) {
        P parameters = policy.getDefinition().createPreferredParameters();
        return new EffectStackEntry<>(Long.MAX_VALUE, .25, policy.createConstantTrajectory(parameters),
                new EffectRegion(.1, .1, .9, .9), .25, ActivationCurve.createFadeIn(0, .5));
    }

    /** Verifies pixel equality after a codec round-trip, including integrated frequency and prepared geometry. */
    private static void verifyRenderingRoundTrip() {
        var trajectory = EffectParameterPolicies.VHS_ROLL.createParameterTrajectory(List.of(
                new Keyframe<>(0, new VHSRollEffect.Parameters(.3, .1, 2, VHSRollEffect.EdgeShape.SHARP),
                        InterpolationMode.LINEAR),
                new Keyframe<>(1, new VHSRollEffect.Parameters(.3, .1, -1, VHSRollEffect.EdgeShape.SHARP),
                        InterpolationMode.SMOOTH),
                new Keyframe<>(2, new VHSRollEffect.Parameters(.3, .1, 0, VHSRollEffect.EdgeShape.SHARP),
                        InterpolationMode.HOLD)));
        Recipe mixed = createMixedRecipe();
        var recipe = new Recipe(mixed.sourceId(), mixed.stack().addConfiguredEffect(
                new EffectStackEntry<>(4172, .25, trajectory, EffectRegion.FULL_IMAGE)),
                mixed.durationSeconds(), mixed.sourcePauses());
        var sources = Map.of("source", FrameSource.fromStillImage(createTestImage(7)),
                "target", FrameSource.fromStillImage(createTestImage(19)));
        var original = RecipeRenderer.prepareRecipe(recipe, sources);
        var decoded = RecipeRenderer.prepareRecipe(
                RecipeJsonCodec.decodeRecipe(RecipeJsonCodec.encodeRecipe(recipe)), sources);
        // Deliberately request frames out of chronological order: no renderer history
        // or prepared geometry is serialized, so decoding must reproduce preparation.
        for (double time : new double[]{3, 0, .5, 1.5, 1, 2.5, .25}) {
            assertImagesEqual(original.renderFrameAtTime(time), decoded.renderFrameAtTime(time), time);
        }
    }

    /**
     * Exercises strict input validation independently of the encoder's happy path.
     * @throws Exception if a test document cannot be constructed
     */
    private static void verifyMalformedDocumentsRejected() throws Exception {
        var parameters = new NoiseEffect.Parameters(20, .6, .1, true, 1);
        var stack = new EffectStack(List.of(new EffectStackEntry<>(Long.MIN_VALUE, 0,
                EffectParameterPolicies.NOISE.createConstantTrajectory(parameters), EffectRegion.FULL_IMAGE)));
        String validJson = RecipeJsonCodec.encodeRecipe(new Recipe("source", stack));
        assertInvalidJson("", "empty document");
        assertInvalidJson("{", "truncated document");
        assertInvalidJson("{\"schemaVersion\":}", "missing JSON value");
        assertInvalidJson("null", "null root");
        assertInvalidJson("[]", "array root");
        assertInvalidJson(validJson + " {}", "trailing document");
        // The parser itself must reject excessive nesting and numeric token length,
        // before the resulting tree could be bound to a recipe record.
        assertParserResourceLimit("{\"sourceId\":" + "[".repeat(1100) + "0" + "]".repeat(1100) + "}");
        assertParserResourceLimit("{\"durationSeconds\":" + "9".repeat(1100) + "}");
        assertInvalidJson("{\"schemaVersion\":1," + validJson.substring(validJson.indexOf('{') + 1), "duplicate field");
        // Duplicate detection must also apply inside a parameter object, not only at the root.
        String duplicateParameter = validJson.replace("\"blockRowCount\" : 20",
                "\"blockRowCount\" : 20, \"blockRowCount\" : 21");
        assertCondition(!duplicateParameter.equals(validJson), "Duplicate parameter fixture was not modified");
        assertInvalidJson(duplicateParameter, "duplicate nested parameter");
        assertInvalidMutation(validJson, root -> root.remove("schemaVersion"), "missing schema version");
        assertInvalidMutation(validJson, root -> root.put("schemaVersion", 0), "obsolete schema version");
        assertInvalidMutation(validJson, root -> root.put("schemaVersion", 1.0), "floating-point schema version");
        assertInvalidMutation(validJson, root -> root.put("schemaVersion", 3), "unknown schema version");
        assertInvalidMutation(validJson, root -> root.put("schemaVersion", "1"), "string version");
        assertInvalidMutation(validJson, root -> root.remove("sourceId"), "missing source identifier");
        assertInvalidMutation(validJson, root -> root.put("sourceId", 42), "numeric source identifier");
        assertInvalidMutation(validJson, root -> root.putNull("sourceId"), "null source identifier");
        assertInvalidMutation(validJson, root -> root.put("durationSeconds", -1), "negative duration");
        assertInvalidMutation(validJson, root -> root.put("durationSeconds", "0"), "string duration");
        assertInvalidMutation(validJson, root -> root.put("unexpected", true), "unknown root field");
        assertInvalidJson(validJson.replace("\"durationSeconds\" : 0.0", "\"durationSeconds\" : 1e400"),
                "overflowed duration");
        assertInvalidMutation(validJson, root -> root.putNull("sourcePauses"), "null pause list");
        assertInvalidMutation(validJson, root -> root.putObject("effects"), "object instead of effect array");
        assertInvalidMutation(validJson, root -> root.putObject("sourcePauses"), "object instead of pause array");
        assertInvalidMutation(validJson, root -> root.putArray("sourcePauses")
                .addObject().put("startSeconds", 0).put("endSeconds", 1), "pause outside output duration");
        assertInvalidMutation(validJson, root -> root.putArray("effects").addNull(), "null occurrence");
        assertInvalidMutation(validJson, root -> effectObject(root).putNull("region"), "null region");
        assertInvalidMutation(validJson, root -> effectObject(root).putArray("parameterKeyframes").addNull(),
                "null keyframe");
        assertInvalidMutation(validJson, root -> ((ObjectNode) effectObject(root).path("parameterKeyframes").get(0))
                .putNull("value"), "null parameter record");
        assertInvalidMutation(validJson, root -> ((ObjectNode) effectObject(root).path("activationKeyframes").get(0))
                .put("value", "1"), "string activation strength");

        assertInvalidMutation(validJson, root -> effectObject(root).put("effect", "java.lang.Runtime"),
                "noncatalog effect identifier");
        assertInvalidMutation(validJson, root -> effectObject(root).put("seed", "42"), "string seed");
        assertInvalidMutation(validJson, root -> effectObject(root).put("seed", 1.5), "fractional seed");
        assertInvalidMutation(validJson, root -> effectObject(root).put("seed",
                java.math.BigInteger.valueOf(Long.MAX_VALUE).add(java.math.BigInteger.ONE)), "overflowed seed");
        assertInvalidMutation(validJson, root -> effectObject(root).put("seed",
                java.math.BigInteger.valueOf(Long.MIN_VALUE).subtract(java.math.BigInteger.ONE)),
                "underflowed seed");
        assertInvalidMutation(validJson, root -> effectObject(root).remove("activationKeyframes"), "missing activation");
        assertInvalidMutation(validJson, root -> effectObject(root).put("startTimeSeconds", -.1),
                "negative effect start");
        assertInvalidMutation(validJson, root -> effectObject(root).put("rendererTimeOffsetSeconds", -.1),
                "negative renderer offset");
        assertInvalidMutation(validJson, root -> effectObject(root).putArray("parameterKeyframes"), "empty trajectory");
        assertInvalidMutation(validJson, root -> parameterObject(root).remove("blockRowCount"), "missing parameter");
        assertInvalidMutation(validJson, root -> parameterObject(root).putNull("blockRowCount"), "null integer");
        assertInvalidMutation(validJson, root -> parameterObject(root).put("blockRowCount", 2.5), "fractional integer");
        assertInvalidMutation(validJson, root -> parameterObject(root).put("allowColorBlocks", "true"), "string Boolean");
        assertInvalidMutation(validJson, root -> parameterObject(root).put("allowColorBlocks", 1), "integer Boolean");
        assertInvalidMutation(validJson, root -> parameterObject(root).putArray("blockRowCount").add(20),
                "array instead of integer");
        assertInvalidMutation(validJson, root -> parameterObject(root).put("blockActivationProbability", "0.6"),
                "string floating-point parameter");
        assertInvalidMutation(validJson, root -> parameterObject(root).put("blockActivationProbability", "NaN"),
                "nonfinite string parameter");
        assertInvalidMutation(validJson, root -> parameterObject(root).put("blockActivationProbability", 2), "invalid native value");
        assertInvalidMutation(validJson, root -> parameterObject(root).put("@class", "java.lang.Runtime"), "type injection");
        assertInvalidMutation(validJson, root -> ((ObjectNode) effectObject(root).path("parameterKeyframes").get(0))
                .put("transitionModeToNext", 0), "numeric enum");
        assertInvalidMutation(validJson, root -> ((ObjectNode) effectObject(root).path("parameterKeyframes").get(0))
                .put("transitionModeToNext", "INVALID"), "unknown enum");
    }

    /**
     * Rejects changes to preparation-dependent settings and nonbinary morph activation.
     * @throws Exception if the test document cannot be constructed
     */
    private static void verifyInvalidMorphConfigurationRejected() throws Exception {
        String json = RecipeJsonCodec.encodeRecipe(createMixedRecipe());
        assertInvalidMutation(json, root -> {
            var morph = (ObjectNode) root.path("effects").get(15);
            var configuration = (ObjectNode) morph.path("parameterKeyframes").get(1)
                    .path("value").path("configuration");
            configuration.put("targetSource", "different-target");
        }, "changing prepared reference between keyframes");
        assertInvalidMutation(json, root -> {
            var morph = (ObjectNode) root.path("effects").get(15);
            ((ObjectNode) morph.path("activationKeyframes").get(0)).put("value", .5);
        }, "fractional morph activation");
        assertInvalidMutation(json, root -> {
            var morph = (ObjectNode) root.path("effects").get(15);
            var preparation = (ObjectNode) morph.path("parameterKeyframes").get(0)
                    .path("value").path("configuration").path("preparation");
            preparation.remove("cellBudget");
        }, "missing nested physical preparation field");
    }

    /**
     * Mutates a known-valid document and verifies that the result is rejected.
     * @param validJson known valid recipe JSON
     * @param mutation one invalid change
     * @param description expected validation case
     * @throws Exception if the test fixture cannot be parsed or encoded
     */
    private static void assertInvalidMutation(String validJson, Consumer<ObjectNode> mutation,
            String description) throws Exception {
        var document = (ObjectNode) DOCUMENT_EDITOR.readTree(validJson);
        mutation.accept(document);
        assertInvalidJson(DOCUMENT_EDITOR.writeValueAsString(document), description);
    }

    /**
     * Locates the first configured effect in a known-valid test document.
     * @param root fixture document
     * @return mutable JSON object for the first occurrence
     */
    private static ObjectNode effectObject(ObjectNode root) {
        return (ObjectNode) root.path("effects").get(0);
    }

    /**
     * Locates the first occurrence's initial parameter record.
     * @param root fixture document
     * @return mutable JSON object containing the parameter fields
     */
    private static ObjectNode parameterObject(ObjectNode root) {
        return (ObjectNode) effectObject(root).path("parameterKeyframes").get(0).path("value");
    }

    /**
     * Requires invalid input to produce the codec's public validation exception.
     * @param json deliberately invalid document
     * @param description validation case included in a failure message
     */
    private static void assertInvalidJson(String json, String description) {
        try {
            RecipeJsonCodec.decodeRecipe(json);
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Accepted invalid JSON: " + description);
    }

    /** Verifies the Jackson resource guard, rather than merely a later schema rejection.
     * @param json document exceeding a parser resource limit
     */
    private static void assertParserResourceLimit(String json) {
        try {
            RecipeJsonCodec.decodeRecipe(json);
        } catch (IllegalArgumentException expected) {
            assertCondition(expected.getCause() instanceof com.fasterxml.jackson.core.exc.StreamConstraintsException,
                    "Expected parser resource-limit exception: " + expected);
            return;
        }
        throw new AssertionError("Accepted oversized JSON token or nesting");
    }

    /**
     * Creates a small asymmetric deterministic ARGB reference without external files.
     * @param colorOffset fixture-specific color offset
     * @return independently owned reference image
     */
    private static BufferedImage createTestImage(int colorOffset) {
        var image = new BufferedImage(12, 8, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int red = (x * 31 + y * 13 + colorOffset) & 255;
                int green = (x * 11 + y * 37 + colorOffset) & 255;
                int blue = (x * 17 + y * 19 + colorOffset) & 255;
                image.setRGB(x, y, (255 << 24) | (red << 16) | (green << 8) | blue);
            }
        }
        return image;
    }

    /**
     * Compares independently rendered images, including dimensions and ARGB pixels.
     * @param expected frame rendered from the original recipe
     * @param actual frame rendered after JSON decoding
     * @param time output time for diagnostic reporting
     */
    private static void assertImagesEqual(BufferedImage expected, BufferedImage actual, double time) {
        int width = expected.getWidth();
        int height = expected.getHeight();
        assertCondition(width == actual.getWidth() && height == actual.getHeight(), "Dimensions differ at " + time);
        assertCondition(Arrays.equals(expected.getRGB(0, 0, width, height, null, 0, width),
                actual.getRGB(0, 0, width, height, null, 0, width)), "Pixels differ at " + time);
    }

    /**
     * Fails the test when a required condition is false.
     * @param condition checked condition
     * @param message failure description
     */
    private static void assertCondition(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
