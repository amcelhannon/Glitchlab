package org.glitchlab.api.recipe;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.type.LogicalType;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.glitchlab.api.EffectRegion;
import org.glitchlab.api.generation.ActivationCurve;
import org.glitchlab.api.generation.EffectParameterPolicies;
import org.glitchlab.api.generation.EffectParameterPolicy;
import org.glitchlab.api.generation.Keyframe;
import org.glitchlab.api.stack.EffectStack;
import org.glitchlab.api.stack.EffectStackEntry;

/**
 * Converts resolved, immutable recipes to and from versioned JSON. File I/O, media
 * lookup and renderer preparation are outside this contract. Only built-in catalog
 * policies can be decoded: an effect identifier selects an existing typed definition,
 * never an arbitrary Java class. No preferred or random parameter generation occurs.
 *
 * <p>The format records configuration, not prepared geometry or media content.
 * Reproducible pixels also require identical source content and renderer algorithms.
 * Java record component names determine the JSON field names, including nested
 * parameter records. Renaming a component or enum identifier can break the schema;
 * evaluate such changes explicitly and revise the schema version when incompatible.
 * See the developer guide, "Recipe configuration — JSON codec".</p>
 */
public final class RecipeJsonCodec {
    /** Version two adds the required PixelSort block size. */
    public static final int SCHEMA_VERSION = 2;

    /** Configured once, then reused without further mutation. */
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                    DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                    DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES,
                    DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                    DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS,
                    MapperFeature.AUTO_DETECT_IS_GETTERS)
            // Preserve record accessor discovery. Disabling regular getter detection
            // also suppresses record components in Jackson 2.21.9. Derived Boolean
            // getters such as EffectRegion.isFullImage() are not document fields.
            .withCoercionConfig(LogicalType.Textual, config -> config
                    .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .build();

    /** Prevents instantiation of this stateless codec. */
    private RecipeJsonCodec() { }

    /**
     * Serializes a resolved recipe using the current schema, including seeds, clocks,
     * region, activation and every parameter keyframe. No renderer is prepared.
     * @param recipe resolved recipe containing built-in effect policies
     * @return formatted JSON document containing the recipe configuration
     * @throws IllegalArgumentException if an effect is unsupported or cannot be encoded
     * @throws NullPointerException if the recipe is null
     */
    public static String encodeRecipe(Recipe recipe) {
        Objects.requireNonNull(recipe, "recipe");
        var effects = new ArrayList<EffectDocument>();
        for (var entry : recipe.stack().entries()) {
            effects.add(encodeEffect(entry));
        }
        var document = new RecipeDocument(SCHEMA_VERSION, recipe.sourceId(),
                recipe.durationSeconds(), recipe.sourcePauses(), effects);
        try {
            return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(document);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("Cannot encode recipe", exception);
        }
    }

    /**
     * Parses one complete JSON document and reconstructs typed effect records and
     * trajectories through their existing validation contracts. The version is
     * checked before binding the document to its schema; older Properties manifests
     * and unknown versions are rejected rather than silently migrated.
     * @param json complete recipe document, not a filesystem path
     * @return resolved recipe without prepared renderers or source providers
     * @throws IllegalArgumentException if JSON, version, fields or configuration are invalid
     * @throws NullPointerException if json is null
     */
    public static Recipe decodeRecipe(String json) {
        Objects.requireNonNull(json, "json");
        try {
            JsonNode root = MAPPER.readTree(json);
            if (root == null || !root.isObject()) {
                throw new IllegalArgumentException("Recipe document must be a JSON object");
            }
            JsonNode version = root.path("schemaVersion");
            if (!version.isIntegralNumber() || !version.canConvertToInt()
                    || version.intValue() != SCHEMA_VERSION) {
                throw new IllegalArgumentException("Unsupported or missing recipe schemaVersion");
            }
            // Jackson accepts surrounding whitespace in enum strings by default.
            // The recipe schema instead requires exact Java enum identifiers.
            for (JsonNode effect : root.path("effects")) {
                for (String keyframes : List.of("activationKeyframes", "parameterKeyframes")) {
                    for (JsonNode frame : effect.path(keyframes)) {
                        validateEnumIdentifier(frame.path("transitionModeToNext"),
                                org.glitchlab.api.generation.InterpolationMode.class);
                    }
                }
            }
            var document = MAPPER.treeToValue(root, RecipeDocument.class);
            var entries = new ArrayList<EffectStackEntry<?>>();
            for (var effect : document.effects()) {
                entries.add(decodeEffect(effect, EffectParameterPolicies.findParameterPolicy(effect.effect())));
            }
            return new Recipe(document.sourceId(), new EffectStack(entries),
                    document.durationSeconds(), document.sourcePauses());
        } catch (JsonProcessingException | IllegalArgumentException | NullPointerException exception) {
            throw new IllegalArgumentException("Invalid recipe JSON: " + exception.getMessage(), exception);
        }
    }

    /**
     * Converts an occurrence to its serialized configuration, omitting the runtime policy.
     * @param entry typed configured occurrence
     * @return document containing resolved values and the stable catalog identifier
     * @throws IllegalArgumentException if the occurrence uses a noncatalog policy
     */
    private static EffectDocument encodeEffect(EffectStackEntry<?> entry) {
        var trajectory = entry.trajectory();
        var policy = trajectory.parameterPolicy();
        if (EffectParameterPolicies.findParameterPolicy(policy.getName()) != policy) {
            throw new IllegalArgumentException("Unsupported parameter policy: " + policy.getName());
        }
        var keyframes = new ArrayList<Keyframe<JsonNode>>();
        for (var keyframe : trajectory.keyframes()) {
            keyframes.add(new Keyframe<>(keyframe.seconds(), MAPPER.valueToTree(keyframe.value()),
                    keyframe.transitionModeToNext()));
        }
        return new EffectDocument(policy.getName(), entry.seed(), entry.rendererTimeOffsetSeconds(),
                entry.startTimeSeconds(), entry.region(), entry.activation().keyframes(), keyframes);
    }

    /**
     * Binds parameter JSON to the type supplied by the selected catalog definition,
     * then constructs the validated trajectory and activation envelope. This preserves
     * manual values, including technically valid settings outside artistic ranges.
     * @param <P> concrete parameter type identified by the catalog policy
     * @param document one serialized occurrence
     * @param policy matching authoritative temporal policy
     * @return immutable configured effect with its original seed and timing
     * @throws JsonProcessingException if a parameter record cannot be decoded
     * @throws IllegalArgumentException if the configuration is invalid
     */
    private static <P> EffectStackEntry<P> decodeEffect(EffectDocument document,
            EffectParameterPolicy<P> policy) throws JsonProcessingException {
        var keyframes = new ArrayList<Keyframe<P>>();
        Class<P> parameterType = policy.getDefinition().getParameterType();
        for (var keyframe : document.parameterKeyframes()) {
            validateRecordEnums(keyframe.value(), parameterType);
            P parameters = MAPPER.treeToValue(keyframe.value(), parameterType);
            keyframes.add(new Keyframe<>(keyframe.seconds(), parameters, keyframe.transitionModeToNext()));
        }
        return new EffectStackEntry<>(document.seed(), document.rendererTimeOffsetSeconds(),
                policy.createParameterTrajectory(keyframes), document.region(),
                document.startTimeSeconds(), new ActivationCurve(document.activationKeyframes()));
    }

    /**
     * Checks enum components of trusted catalog record types, including nested
     * morph settings. Jackson continues to validate all other shapes and fields.
     * @param value raw parameter record JSON
     * @param type catalog-selected parameter record type
     */
    private static void validateRecordEnums(JsonNode value, Class<?> type) {
        if (!type.isRecord()) return;
        for (var component : type.getRecordComponents()) {
            JsonNode member = value.path(component.getName());
            if (component.getType().isEnum()) validateEnumIdentifier(member, component.getType());
            else if (component.getType().isRecord()) validateRecordEnums(member, component.getType());
        }
    }

    /**
     * Requires a textual, case-sensitive, unpadded declared enum identifier.
     * @param value raw JSON enum token
     * @param type trusted Java enum type
     * @throws IllegalArgumentException if the token is not an exact identifier
     */
    private static void validateEnumIdentifier(JsonNode value, Class<?> type) {
        if (value.isTextual()) {
            for (Object constant : type.getEnumConstants()) {
                if (((Enum<?>) constant).name().equals(value.textValue())) return;
            }
        }
        throw new IllegalArgumentException("Expected an exact " + type.getSimpleName() + " identifier");
    }

    /**
     * Version-two document envelope. Record component names define the JSON fields.
     * @param schemaVersion document schema version
     * @param sourceId logical main media identifier
     * @param durationSeconds output duration in seconds
     * @param sourcePauses ordered output-time source pauses
     * @param effects ordered configured effect occurrences
     */
    private record RecipeDocument(int schemaVersion, String sourceId, double durationSeconds,
            List<Recipe.SourcePause> sourcePauses, List<EffectDocument> effects) { }

    /**
     * Version-two occurrence format. Parameter values remain JSON nodes until the
     * exact effect policy is resolved, rather than requesting polymorphic type loading.
     * @param effect stable catalog identifier
     * @param seed signed 64-bit renderer seed
     * @param rendererTimeOffsetSeconds initial renderer-local time in seconds
     * @param startTimeSeconds output time at which the occurrence begins
     * @param region normalized region
     * @param activationKeyframes native activation values over effect-local time
     * @param parameterKeyframes resolved parameter values over effect-local time
     */
    private record EffectDocument(String effect, long seed, double rendererTimeOffsetSeconds,
            double startTimeSeconds, EffectRegion region, List<Keyframe<Double>> activationKeyframes,
            List<Keyframe<JsonNode>> parameterKeyframes) { }
}
